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

package com.maxrave.domain.data.model.analytics

import com.maxrave.domain.data.entities.analytics.query.PlaybackSample
import com.maxrave.domain.data.entities.analytics.query.SongPlaySample
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toInstant
import kotlinx.datetime.toLocalDateTime
import kotlin.time.ExperimentalTime
import kotlin.time.Instant

/**
 * The listening sessions inside a span. [longestDay] is the day the longest session started on, and
 * [longestFirstPlay] and [longestLastPlay] name that session: see [ListeningSession.firstPlay].
 */
data class SessionSummary(
    val count: Int = 0,
    val longestSeconds: Long = 0,
    val longestDay: LocalDate? = null,
    val longestFirstPlay: LocalDateTime? = null,
    val longestLastPlay: LocalDateTime? = null,
)

/** One song of a session: when it first began there, and its [plays] in all, so a song on repeat is one of these. */
data class SessionSong(
    val videoId: String,
    val startedAt: LocalDateTime,
    val plays: Int,
)

/** One listening session: its [songs] in the order they were first heard. */
data class ListeningSession(
    val start: LocalDateTime,
    val end: LocalDateTime,
    val listenedSeconds: Long,
    val songs: List<SessionSong>,
    /**
     * The stored `timestamp` of the first play to end, and of the last: asking for the plays between
     * the two gives this session again, whole and alone, since no other one comes within half an hour.
     */
    val firstPlay: LocalDateTime,
    val lastPlay: LocalDateTime,
) {
    /** The songs whose covers stand for the session. */
    val coverSongs: List<String> get() = songs.take(3).map { it.videoId }
}

/** A break longer than this between plays starts a new session (LastWave's rule, `SESSION_GAP_MS`). */
const val SESSION_GAP_SECONDS: Long = 30 * 60

private class Span<T>(
    val play: T,
    val timestamp: LocalDateTime,
    val start: Long,
    val end: Long,
    val seconds: Long,
)

/**
 * Groups [plays] into listening sessions, oldest first, each with its plays in the order they began.
 *
 * A play is written when its track is left, so `timestamp` is its END and `timestamp −
 * listenedSecond` estimates its start. The estimate is only as good as `listenedSecond`, which is
 * the playback position when the track was left (the whole length from 80% on): a far seek in a
 * long track makes the play look longer than it was, which is how "Total listened time" counts it
 * too. Times go through `toInstant(TimeZone.UTC)` because that is how the column is encoded.
 *
 * Plays are ordered by start and merged as intervals, not compared pairwise: plays synced from
 * other devices overlap, and a podcast on one device can bridge two plays on another.
 * A session's length is the listened seconds of its plays, so pauses do not count.
 */
@OptIn(ExperimentalTime::class)
private fun <T> grouped(
    plays: List<T>,
    gapSeconds: Long,
    timestamp: (T) -> LocalDateTime,
    listenedSecond: (T) -> Long,
): List<List<Span<T>>> {
    val spans =
        plays
            .map { play ->
                val end = timestamp(play).toInstant(TimeZone.UTC).epochSeconds
                val seconds = listenedSecond(play).coerceAtLeast(0)
                Span(play, timestamp(play), start = end - seconds, end = end, seconds = seconds)
            }.sortedBy { it.start }
    val sessions = mutableListOf<MutableList<Span<T>>>()
    var sessionEnd = Long.MIN_VALUE
    spans.forEach { span ->
        if (sessions.isEmpty() || span.start - sessionEnd > gapSeconds) {
            sessions += mutableListOf(span)
            sessionEnd = span.end
        } else {
            sessions.last() += span
            sessionEnd = maxOf(sessionEnd, span.end)
        }
    }
    return sessions
}

@OptIn(ExperimentalTime::class)
private fun Long.toWallClock(): LocalDateTime = Instant.fromEpochSeconds(this).toLocalDateTime(TimeZone.UTC)

/** How many sessions [plays] make and which one is the longest; see [grouped] for what a session is. */
fun listeningSessions(
    plays: List<PlaybackSample>,
    gapSeconds: Long = SESSION_GAP_SECONDS,
): SessionSummary {
    val sessions = grouped(plays, gapSeconds, PlaybackSample::timestamp, PlaybackSample::listenedSecond)
    val longest = sessions.maxByOrNull { session -> session.sumOf { it.seconds } } ?: return SessionSummary()
    return SessionSummary(
        count = sessions.size,
        longestSeconds = longest.sumOf { it.seconds },
        longestDay = longest.first().start.toWallClock().date,
        longestFirstPlay = longest.minOf { it.timestamp },
        longestLastPlay = longest.maxOf { it.timestamp },
    )
}

/** The sessions [plays] make, oldest first; see [grouped] for what a session is. */
fun sessionsOf(plays: List<SongPlaySample>): List<ListeningSession> =
    grouped(plays, SESSION_GAP_SECONDS, SongPlaySample::timestamp, SongPlaySample::listenedSecond).map { session ->
        ListeningSession(
            start = session.first().start.toWallClock(),
            end = session.maxOf { it.end }.toWallClock(),
            listenedSeconds = session.sumOf { it.seconds },
            songs =
                session.groupBy { it.play.videoId }.map { (videoId, heard) ->
                    SessionSong(videoId, heard.first().start.toWallClock(), heard.size)
                },
            firstPlay = session.minOf { it.timestamp },
            lastPlay = session.maxOf { it.timestamp },
        )
    }
