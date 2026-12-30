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

package com.maxrave.data.agent

import com.maxrave.domain.data.model.agent.AgentSuggestions
import com.maxrave.domain.data.model.agent.DayMoment
import com.maxrave.domain.data.model.aitools.AiCaller
import com.maxrave.domain.data.model.aitools.AiTool
import com.maxrave.domain.data.model.aitools.AiToolAccess
import com.maxrave.domain.data.model.aitools.AiToolAnswer
import com.maxrave.domain.data.model.aitools.AiToolUse
import com.maxrave.domain.data.model.aitools.AiToolView
import com.maxrave.domain.data.model.aitools.AiToolsSettings
import com.maxrave.domain.extension.epochMillisToLocalDateTime
import com.maxrave.domain.repository.AiToolsRepository
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds
import kotlin.time.ExperimentalTime
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toInstant
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

@OptIn(ExperimentalTime::class)
class AgentSuggesterTest {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var artists = (1..5).map { "Artist $it" }
    private var genres = (1..3).map { "Genre $it" }
    private var songs = listOf("Song")

    /** What the tool says instead of an answer, as it does when the history may not be read. */
    private var refusal: String? = null

    /** An artist has to be looked up online first. */
    private var lookup = CompletableDeferred(Unit)
    private var time = at(12, 0)

    private fun at(
        hour: Int,
        minute: Int,
        day: Int = 10,
    ) = LocalDateTime(2026, 11, day, hour, minute).toInstant(TimeZone.currentSystemDefault()).toEpochMilliseconds()

    private val tools =
        object : AiToolsRepository {
            override val settings = MutableStateFlow(AiToolsSettings(isAgentOn = true))
            override val uses = MutableSharedFlow<AiToolUse>()
            override val views = MutableSharedFlow<AiToolView>()
            override val reordered = MutableSharedFlow<Long>()

            override suspend fun update(change: (AiToolsSettings) -> AiToolsSettings) = error("Nobody ticks anything here")

            override fun tools(caller: AiCaller): Flow<List<AiTool>> = error("The tool itself says whether it may be used")

            override suspend fun call(
                name: String,
                arguments: JsonObject,
                caller: String,
                from: AiCaller,
                stillOpen: () -> Boolean,
                granted: Set<AiToolAccess>,
                agreed: Boolean,
                extendsQueue: Boolean,
                onAdded: (done: Int, total: Int) -> Unit,
            ): AiToolAnswer {
                assertEquals("listening_stats", name)
                assertEquals(AiCaller.AGENT, from)
                assertTrue(granted.isEmpty())
                assertEquals(JsonPrimitive("month"), arguments["period"])
                refusal?.let { return AiToolAnswer(it, isError = true) }
                val (field, all) =
                    when (val kind = (arguments["kind"] as JsonPrimitive).content) {
                        "songs" -> "title" to songs
                        "artists" -> "name" to artists.also { lookup.await() }
                        "genres" -> "name" to genres
                        else -> error("Unexpected kind: $kind")
                    }
                val limit = (arguments["limit"] as JsonPrimitive).content.toInt()
                return AiToolAnswer("""{"from":"2026-10-12","items":[${all.take(limit).joinToString { """{"$field":"$it","plays":3}""" }}]}""")
            }
        }

    private val suggester = suggester()

    private fun suggester() = AgentSuggesterImpl(scope, tools, now = { time })

    @AfterTest
    fun end() = scope.cancel()

    private fun test(work: suspend () -> Unit) = runBlocking { withTimeout(20.seconds) { work() } }

    private suspend fun suggested(): AgentSuggestions = assertNotNull(suggester.suggest())

    @Test
    fun `each part of the day has its music, and an end the listener would name`() =
        test {
            val day =
                listOf(
                    Triple(5 to 0, DayMoment.MORNING, null),
                    Triple(10 to 59, DayMoment.MORNING, null),
                    Triple(11 to 0, DayMoment.DAY, "10 14:00"),
                    Triple(11 to 29, DayMoment.DAY, "10 14:00"),
                    Triple(11 to 30, DayMoment.DAY, "10 15:00"),
                    Triple(16 to 59, DayMoment.DAY, "10 20:00"),
                    Triple(17 to 0, DayMoment.EVENING, "10 20:00"),
                    Triple(20 to 59, DayMoment.EVENING, "11 00:00"),
                    Triple(21 to 0, DayMoment.NIGHT, "10 22:00"),
                    Triple(22 to 20, DayMoment.NIGHT, "10 23:30"),
                    Triple(22 to 30, DayMoment.NIGHT, "10 23:30"),
                    Triple(22 to 31, DayMoment.NIGHT, "11 00:00"),
                    Triple(23 to 45, DayMoment.NIGHT, "11 01:00"),
                    Triple(0 to 0, DayMoment.NIGHT, "10 01:00"),
                    Triple(4 to 59, DayMoment.NIGHT, "10 06:00"),
                )
            for ((clock, moment, end) in day) {
                // Some seconds into the minute, which are not to show in the end.
                time = at(clock.first, clock.second) + 42_500
                val suggestions = suggested()
                val until = suggestions.until?.let(::epochMillisToLocalDateTime)
                val said = until?.let { "${it.day} ${it.hour.toString().padStart(2, '0')}:${it.minute.toString().padStart(2, '0')}" }
                assertEquals(moment to end, suggestions.moment to said, "at $clock")
                assertEquals(0, until?.second ?: 0, "at $clock")
            }
        }

    @Test
    fun `nothing is suggested from a history that may not be read or is empty`() =
        test {
            refusal = "The user has not allowed this"
            assertNull(suggester.suggest())
            refusal = null
            artists = emptyList()
            genres = emptyList()
            songs = emptyList()
            assertNull(suggester.suggest())
        }

    @Test
    fun `what is missing is left out, and the rest is there`() =
        test {
            artists = emptyList()
            val noArtist = assertNotNull(suggester().suggest())
            assertNull(noArtist.artist)
            assertTrue(noArtist.genre in genres)
            artists = listOf("Artist 1")
            genres = emptyList()
            assertEquals("Artist 1" to null, suggester().suggest()?.let { it.artist to it.genre })
            artists = listOf("An orchestra with the names of all of its soloists", "Artist 2")
            assertEquals("Artist 2", suggester().suggest()?.artist)
        }

    @Test
    fun `the pick stays for the hour and is another one in the next`() =
        test {
            val picks =
                (0..48).map { hour ->
                    val day = 10 + hour / 24
                    time = at(hour % 24, 0, day)
                    val first = suggested().let { it.artist to it.genre }
                    time = at(hour % 24, 59, day)
                    assertEquals(first, suggested().let { it.artist to it.genre })
                    first
                }
            for ((one, next) in picks.zipWithNext()) assertTrue(one.first != next.first && one.second != next.second, "$one, then $next")
            assertEquals(artists.toSet(), picks.map { it.first }.toSet())
            assertEquals(genres.toSet(), picks.map { it.second }.toSet())
            // The same hour a day later.
            assertTrue(picks.zip(picks.drop(24)).all { (one, later) -> one.first != later.first && one.second != later.second })
        }

    @Test
    fun `the chat does not wait for a slow answer, which is there when it opens again`() =
        test {
            lookup = CompletableDeferred()
            assertNull(suggester.suggest())
            lookup.complete(Unit)
            suggested()
            lookup = CompletableDeferred()
            suggested()
        }

    @Test
    fun `what is remembered does not show once the history may not be read, or is cleared`() =
        test {
            suggested()
            refusal = "Kilo is not told what was listened to"
            assertNull(suggester.suggest())
            refusal = null
            suggested()
            artists = emptyList()
            genres = emptyList()
            songs = emptyList()
            assertNull(suggester.suggest())
        }
}
