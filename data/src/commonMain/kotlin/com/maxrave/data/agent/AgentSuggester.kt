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
import com.maxrave.domain.extension.epochMillisToLocalDateTime
import com.maxrave.domain.manager.AgentSuggester
import com.maxrave.domain.repository.AiToolsRepository
import kotlin.time.Clock
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.ExperimentalTime
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put

private const val STATS = "listening_stats"

/** What the tools call the agent. */
private const val LABEL = "SimpMusic"
private const val ARTISTS = 5
private const val GENRES = 3

/** A longer name is passed over: its suggestion would be wider than the chat. */
private const val LONGEST_NAME = 40

/** The row of suggestions is held back no longer than this. */
private val PATIENCE = 300.milliseconds
private const val MINUTE_MS = 60_000L

/**
 * Asks the agent's own tool what was played most, so that whatever keeps the history from the agent keeps it from here too.
 */
@OptIn(ExperimentalTime::class)
internal class AgentSuggesterImpl(
    scope: CoroutineScope,
    private val tools: AiToolsRepository,
    private val now: () -> Long = { Clock.System.now().toEpochMilliseconds() },
) : AgentSuggester {
    private class Played(
        val artists: List<String>,
        val genres: List<String>,
    )

    // An artist nobody has opened is looked up online, which goes on when the chat no longer waits for it.
    private val work = CoroutineScope(SupervisorJob(scope.coroutineContext[Job]) + Dispatchers.Default)

    /** What was read last, in memory alone, for the next chat to begin with at once. */
    private val known = MutableStateFlow<Played?>(null)

    override suspend fun suggest(): AgentSuggestions? {
        val reading = work.async { read().also { known.value = it } }
        // It can have been unticked or cleared since, and then what is remembered may not show either.
        val remembered = known.value?.let { last -> work.async { last.takeIf { hasHistory() } } }
        withTimeoutOrNull(PATIENCE) { reading.join() }
        val played = if (reading.isCompleted) reading.await() else remembered?.takeIf { it.isCompleted }?.await()
        return played?.let(::suggestions)
    }

    private suspend fun read(): Played? {
        val artists = names("artists", ARTISTS) ?: return null
        val genres = names("genres", GENRES) ?: return null
        return Played(artists, genres).takeIf { artists.isNotEmpty() || genres.isNotEmpty() }
    }

    private suspend fun hasHistory() = !rows("songs", 1).isNullOrEmpty()

    private suspend fun names(
        kind: String,
        limit: Int,
    ): List<String>? =
        rows(kind, limit)?.mapNotNull { row ->
            (row["name"] as? JsonPrimitive)?.content?.takeIf { it.isNotBlank() && it.length <= LONGEST_NAME }
        }

    /** What was played most in the last 30 days, null when the history may not be read. */
    private suspend fun rows(
        kind: String,
        limit: Int,
    ): List<JsonObject>? {
        val arguments =
            buildJsonObject {
                put("kind", kind)
                put("period", "month")
                put("limit", limit)
            }
        val answer = tools.call(STATS, arguments, LABEL, AiCaller.AGENT)
        if (answer.isError) return null
        return Json.parseToJsonElement(answer.text).jsonObject.getValue("items").jsonArray.map { it.jsonObject }
    }

    private fun suggestions(played: Played): AgentSuggestions {
        val millis = now()
        val time = epochMillisToLocalDateTime(millis)
        val moment =
            when (time.hour) {
                in 5..10 -> DayMoment.MORNING
                in 11..16 -> DayMoment.DAY
                in 17..20 -> DayMoment.EVENING
                else -> DayMoment.NIGHT
            }
        // In minutes of the listener's own day: the hours of some time zones do not begin with those of UTC.
        val minute = time.hour * 60 + time.minute
        val end =
            when (moment) {
                DayMoment.MORNING -> null
                // The full hour about three hours from now: an evening's work, a dinner with friends.
                DayMoment.DAY, DayMoment.EVENING -> (minute + 3 * 60 + 30) / 60 * 60
                // The next half hour that is at least an hour away.
                DayMoment.NIGHT -> (minute + 60 + 29) / 30 * 30
            }
        // Others each hour, and others at the same hour of the next day.
        val turn = time.dayOfYear + time.hour
        return AgentSuggestions(
            moment = moment,
            until = end?.let { millis - millis % MINUTE_MS + (it - minute) * MINUTE_MS },
            artist = played.artists.inTurn(turn),
            genre = played.genres.inTurn(turn),
        )
    }

    private fun List<String>.inTurn(turn: Int): String? = if (isEmpty()) null else this[turn % size]
}
