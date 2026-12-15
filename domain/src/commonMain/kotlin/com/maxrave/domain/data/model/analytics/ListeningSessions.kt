package com.maxrave.domain.data.model.analytics

import com.maxrave.domain.data.entities.analytics.query.PlaybackSample
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toInstant
import kotlinx.datetime.toLocalDateTime
import kotlin.time.ExperimentalTime
import kotlin.time.Instant

/** The listening sessions inside a span. [longestDay] is the day the longest session started on. */
data class SessionSummary(
    val count: Int = 0,
    val longestSeconds: Long = 0,
    val longestDay: LocalDate? = null,
)

/** A break longer than this between plays starts a new session (LastWave's rule, `SESSION_GAP_MS`). */
const val SESSION_GAP_SECONDS: Long = 30 * 60

/**
 * Groups [plays] into listening sessions.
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
fun listeningSessions(
    plays: List<PlaybackSample>,
    gapSeconds: Long = SESSION_GAP_SECONDS,
): SessionSummary {
    if (plays.isEmpty()) return SessionSummary()
    data class Span(
        val start: Long,
        val end: Long,
        val seconds: Long,
    )
    val spans =
        plays
            .map { play ->
                val end = play.timestamp.toInstant(TimeZone.UTC).epochSeconds
                val seconds = play.listenedSecond.coerceAtLeast(0)
                Span(start = end - seconds, end = end, seconds = seconds)
            }.sortedBy { it.start }

    var count = 0
    var longestSeconds = -1L
    var longestStart = 0L
    var sessionStart = 0L
    var sessionEnd = Long.MIN_VALUE
    var sessionSeconds = 0L

    fun closeSession() {
        count++
        if (sessionSeconds > longestSeconds) {
            longestSeconds = sessionSeconds
            longestStart = sessionStart
        }
    }

    spans.forEachIndexed { index, span ->
        if (index == 0 || span.start - sessionEnd > gapSeconds) {
            if (index > 0) closeSession()
            sessionStart = span.start
            sessionEnd = span.end
            sessionSeconds = span.seconds
        } else {
            sessionEnd = maxOf(sessionEnd, span.end)
            sessionSeconds += span.seconds
        }
    }
    closeSession()
    val longestDay =
        Instant
            .fromEpochSeconds(longestStart)
            .toLocalDateTime(TimeZone.UTC)
            .date
    return SessionSummary(count = count, longestSeconds = longestSeconds.coerceAtLeast(0), longestDay = longestDay)
}
