/*
 * SimpMusic - https://github.com/maxrave-dev/SimpMusic
 * Copyright (C) 2023-present maxrave-dev and contributors
 *
 * Licensed under the GNU General Public License v3.0 with additional terms
 * under section 7 (see the LICENSE file). In short:
 * - Do not use this code in closed-source or non-GPL software. Any software
 *   that includes it and is distributed must be released, with its full
 *   source code, under the GPL v3.
 * - Keep this notice intact and show "Based on SimpMusic by maxrave-dev"
 *   in the app's About or Credits screen.
 * - Give modified versions a different name, application ID and icon, and do
 *   not use the SimpMusic name or logo.
 * - Do not use this code to train, fine-tune or evaluate AI models.
 *
 * Violations will be reported, including DMCA takedown notices to the
 * hosting service or app store.
 */

package com.maxrave.data.aitools

import com.maxrave.domain.data.model.aitools.AiAllowance
import com.maxrave.domain.data.model.aitools.AiCaller
import com.maxrave.domain.data.model.aitools.AiPreview
import com.maxrave.domain.data.model.aitools.AiPreviewAnswer
import com.maxrave.domain.data.model.aitools.AiPreviewKind
import com.maxrave.domain.data.model.aitools.AiTool
import com.maxrave.domain.data.model.aitools.AiToolAccess
import com.maxrave.domain.data.model.aitools.AiToolChange
import com.maxrave.domain.data.model.aitools.AiToolUse
import com.maxrave.domain.data.model.browse.album.Track
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.datetime.LocalDate
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull

/** Why a tool did nothing, or no more than it did, in words for the AI. */
internal open class ToolFailure(message: String) : Exception(message)

/** How a refusal by the switches begins. */
internal const val NOT_ALLOWED = "Not allowed"

/** Each thing to tick, as the settings call it. */
private val AiToolAccess.label: String
    get() =
        when (this) {
            AiToolAccess.LISTEN -> ""
            AiToolAccess.LIBRARY -> "My library"
            AiToolAccess.HISTORY -> "Listening history"
            AiToolAccess.PLAY -> "Play music"
            AiToolAccess.QUEUE -> "Change the queue"
            AiToolAccess.SAVE -> "Like, save and follow"
            AiToolAccess.PLAYLISTS -> "Change playlists"
            AiToolAccess.SOUND -> "Change the sound"
            AiToolAccess.OUTPUTS -> "Choose where it plays"
            AiToolAccess.VIEW -> "Open pages in the app"
        }

/** How many songs of a long playlist a preview shows. */
private const val PREVIEW_SONGS = 200

internal fun fail(message: String): Nothing = throw ToolFailure(message)

internal class ToolEntry(val tool: AiTool, val run: suspend (ToolCall) -> JsonObject)

/** One call of a tool: what it was given, and whether what it needs is still allowed. */
internal class ToolCall(
    val arguments: ToolArguments,
    val caller: String,
    private val from: AiCaller,
    access: AiToolAccess,
    private val allowance: Flow<AiAllowance>,
    private val previews: AiPreviewsImpl,
    private val stillOpen: () -> Boolean,
    private val told: (AiToolUse) -> Unit,
    private val granted: Set<AiToolAccess> = emptySet(),
    private val agreed: Boolean = false,
    /** What is added to the queue is a part of the music that plays, and no song that was queued by hand. */
    val extendsQueue: Boolean = false,
    /** Hears how many of how many songs a playlist has got so far. */
    val onAdded: (done: Int, total: Int) -> Unit = { _, _ -> },
) {
    private val needed = mutableSetOf(access)

    val isAgent get() = from == AiCaller.AGENT

    /** See [AiToolAnswer.startedAs]. */
    var startedAs: Int? = null

    /** What it answers with can come from there: it has asked whether it may. */
    val tellsHistory get() = AiToolAccess.HISTORY in needed

    private fun AiAllowance.lets(access: AiToolAccess) = allows(access) || enabled && access in granted

    /** Asked as the call begins, right before it changes anything, and before the answer goes out. */
    suspend fun check() {
        val now = allowance.first()
        if (!stillOpen()) fail("SimpMusic no longer takes calls this way. Connect again")
        val refused = needed.firstOrNull { !now.lets(it) } ?: return
        if (!now.enabled) fail("$NOT_ALLOWED. The user has switched this off in SimpMusic: Settings, AI")
        fail("$NOT_ALLOWED. The user can tick \"${refused.label}\" in SimpMusic: Settings, AI")
    }

    /**
     * Shows the user what is about to change, and comes back once they have said yes. To be called before the change has
     * its turn, which would hold up every other one for as long as the user thinks.
     */
    suspend fun preview(
        kind: AiPreviewKind,
        name: String,
        newName: String? = null,
        after: String? = null,
        songs: List<Track> = emptyList(),
        total: Int = 0,
    ): AiPreviewAnswer {
        if (agreed) return AiPreviewAnswer(accepted = true)
        // Nothing is shown of what would be refused anyway.
        check()
        val asked = AiPreview(0, from, caller, kind, name, newName, after, songs.take(PREVIEW_SONGS), total)
        // What may no longer be done is not left standing there, in the way of the next one.
        val forbidden = allowance.filter { now -> needed.any { !now.lets(it) } }.map { null }
        return merge(flow<AiPreviewAnswer?> { emit(previews.ask(asked)) }, forbidden).first() ?: run {
            check()
            fail(NOT_ALLOWED)
        }
    }

    suspend fun need(access: AiToolAccess) {
        needed += access
        check()
    }

    /**
     * Has the user hear of [change], about [count] songs or the thing called [name]. For the work itself to say, right
     * after it is done: the answer can be too early for that, and with nobody left to wait for it there is none.
     */
    fun tell(change: AiToolChange, count: Int = 0, name: String? = null) = told(AiToolUse(from, caller, change, count, name))

    /** Whether the answer may also tell of [access]. One that does is refused when that ends before it goes out. */
    suspend fun sees(access: AiToolAccess): Boolean = allowance.first().lets(access).also { if (it) needed += access }
}

/** The arguments of a call. Whatever is not as the tool's schema says ends the call with a sentence that names it. */
internal class ToolArguments(private val values: JsonObject) {
    operator fun get(name: String): JsonElement? = values[name].takeUnless { it is JsonNull }

    private fun primitive(name: String, takes: String): JsonPrimitive? {
        val value = get(name) ?: return null
        return value as? JsonPrimitive ?: fail("$name takes $takes")
    }

    fun text(name: String, max: Int): String? {
        val takes = "a text of 1 to $max characters"
        val value = primitive(name, takes) ?: return null
        val text = value.content.trim()
        if (!value.isString || text.isEmpty() || text.length > max) fail("$name takes $takes")
        return text
    }

    fun word(name: String, words: List<String>): String? {
        val takes = "one of: ${words.joinToString()}"
        val value = primitive(name, takes) ?: return null
        return value.content.takeIf { value.isString && it in words } ?: fail("$name takes $takes")
    }

    fun whole(name: String, range: IntRange): Int? {
        val takes = "a whole number from ${range.first} to ${range.last}"
        val value = primitive(name, takes) ?: return null
        return value.intOrNull?.takeIf { !value.isString && it in range } ?: fail("$name takes $takes")
    }

    fun number(name: String): Double? {
        val takes = "a number, 0 or more"
        val value = primitive(name, takes) ?: return null
        return value.doubleOrNull?.takeIf { !value.isString && it.isFinite() && it >= 0.0 } ?: fail("$name takes $takes")
    }

    fun decimal(name: String, range: ClosedFloatingPointRange<Double>): Float? {
        val takes = "a number from ${range.start} to ${range.endInclusive}"
        val value = primitive(name, takes) ?: return null
        return value.decimalIn(range) ?: fail("$name takes $takes")
    }

    fun decimals(name: String, count: Int, range: ClosedFloatingPointRange<Double>): List<Float>? {
        val takes = "a list of $count numbers from ${range.start} to ${range.endInclusive}"
        val value = get(name) ?: return null
        val list = (value as? JsonArray)?.takeIf { it.size == count } ?: fail("$name takes $takes")
        return list.map { it.decimalIn(range) ?: fail("$name takes $takes") }
    }

    private fun JsonElement.decimalIn(range: ClosedFloatingPointRange<Double>): Float? =
        (this as? JsonPrimitive)?.takeUnless { it.isString }?.doubleOrNull?.takeIf { it in range }?.toFloat()

    fun flag(name: String): Boolean? {
        val value = primitive(name, "true or false") ?: return null
        return value.booleanOrNull?.takeIf { !value.isString } ?: fail("$name takes true or false")
    }

    fun date(name: String): LocalDate? {
        val takes = "a date like 2026-01-31"
        val value = primitive(name, takes) ?: return null
        return runCatching { LocalDate.parse(value.content) }.getOrNull() ?: fail("$name takes $takes")
    }

    private fun texts(name: String, max: Int): List<String>? {
        val takes = "a list of 1 to $max texts"
        val value = get(name) ?: return null
        val texts = (value as? JsonArray)?.map { (it as? JsonPrimitive)?.takeIf(JsonPrimitive::isString)?.content ?: fail("$name takes $takes") }
        if (texts == null || texts.size !in 1..max) fail("$name takes $takes")
        return texts
    }

    /** Each of them once, in their order: an id and a link can name the same thing. */
    fun ids(name: String, max: Int): List<AiItemId>? = texts(name, max)?.map(::itemId)?.distinct()

    fun id(name: String): AiItemId? = text(name, MAX_ID)?.let(::itemId)

    fun songs(name: String, max: Int): List<String>? =
        ids(name, max)?.map { if (it.kind == AiItemId.Kind.SONG) it.value else fail("$name takes songs only, and $it is none") }

    /** A place in the queue. They are texts because they are longer than what a number holds in JavaScript. */
    fun rows(name: String, max: Int): List<Long>? = texts(name, max)?.map { row(name, it) }?.distinct()

    /** Every row once: one that stands there twice is a mistake that must not be guessed away. */
    fun eachRow(name: String, max: Int): List<Long>? =
        texts(name, max)?.map { row(name, it) }?.also { rows ->
            if (rows.distinct().size != rows.size) fail("$name has a row twice")
        }

    /** To the letter, spaces at its ends too. */
    fun exact(name: String): String? {
        val value = primitive(name, "a text") ?: return null
        return value.content.takeIf { value.isString } ?: fail("$name takes a text")
    }

    fun row(name: String): Long? = text(name, MAX_ID)?.let { row(name, it) }

    private fun row(name: String, text: String): Long = text.toLongOrNull() ?: fail("$name takes what other tools give as \"row\"")

    private fun itemId(text: String): AiItemId =
        AiItemId.of(text) ?: fail(
            "${text.take(ECHO)} is no id. Ids come from the answers of the other tools, like song:… or album:…, " +
                "and links of YouTube to a song, an album, an artist or a playlist are taken too",
        )

    /** Songs known by their title and who they are by. */
    fun wanted(name: String, max: Int): List<Pair<String, String>>? {
        val takes = "a list of 1 to $max songs, each with a title and an artist"
        val value = get(name) ?: return null
        val songs = (value as? JsonArray)?.takeIf { it.size in 1..max } ?: fail("$name takes $takes")
        return songs.map { song ->
            val fields = (song as? JsonObject)?.takeIf { it.keys == setOf("title", "artist") } ?: fail("$name takes $takes")
            ToolArguments(fields).run { text("title", MAX_TITLE).required("title") to text("artist", MAX_TITLE).required("artist") }
        }
    }

    private companion object {
        // A link carries more than what it names.
        const val MAX_ID = 1_000
        const val MAX_TITLE = 200
        const val ECHO = 40
    }
}

internal fun <T : Any> T?.required(name: String): T = this ?: fail("$name is missing")

/**
 * Changes of one kind, one after another. Whoever still waits can go away and nothing happens; what has begun runs in
 * [scope] to its end, also when nobody waits for it any more.
 */
internal class Turn(private val scope: CoroutineScope) {
    private val mutex = Mutex()

    suspend fun lock() = mutex.lock()

    fun unlock() = mutex.unlock()

    suspend fun <T> take(call: ToolCall, work: suspend () -> T): T {
        mutex.lock()
        return begin(call, work).await()
    }

    /** Null when others were not done within [limitMs]. */
    suspend fun <T> takeWithin(limitMs: Long, call: ToolCall, work: suspend () -> T): Deferred<T>? {
        var locked = false
        try {
            withTimeoutOrNull(limitMs) {
                mutex.lock()
                locked = true
            }
        } catch (gone: CancellationException) {
            if (locked) mutex.unlock()
            throw gone
        }
        return if (locked) begin(call, work) else null
    }

    private fun <T> begin(call: ToolCall, work: suspend () -> T): Deferred<T> {
        val job =
            scope.async {
                call.check()
                work()
            }
        job.invokeOnCompletion { mutex.unlock() }
        return job
    }
}
