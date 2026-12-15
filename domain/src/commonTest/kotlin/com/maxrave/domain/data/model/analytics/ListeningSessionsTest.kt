package com.maxrave.domain.data.model.analytics

import com.maxrave.domain.data.entities.analytics.query.PlaybackSample
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlin.test.Test
import kotlin.test.assertEquals

class ListeningSessionsTest {
    // A play is stored at its END; listenedSecond is how long it lasted.
    private fun play(
        day: Int,
        hour: Int,
        minute: Int,
        second: Int = 0,
        listened: Long,
    ) = PlaybackSample(LocalDateTime(2026, 12, day, hour, minute, second), listened)

    @Test
    fun emptyHasNoSession() {
        assertEquals(SessionSummary(), listeningSessions(emptyList()))
    }

    @Test
    fun onePlayIsOneSession() {
        val summary = listeningSessions(listOf(play(1, 9, 5, listened = 300)))
        assertEquals(1, summary.count)
        assertEquals(300, summary.longestSeconds)
        assertEquals(LocalDate(2026, 12, 1), summary.longestDay)
    }

    @Test
    fun aGapOfExactlyThirtyMinutesStaysInTheSession() {
        // First ends 09:05; second lasts 5 minutes and ends 09:40, so it starts 09:35: a 30:00 gap.
        val summary = listeningSessions(listOf(play(1, 9, 5, listened = 300), play(1, 9, 40, listened = 300)))
        assertEquals(1, summary.count)
        assertEquals(600, summary.longestSeconds)
    }

    @Test
    fun aGapOfThirtyMinutesAndOneSecondStartsANewSession() {
        val summary = listeningSessions(listOf(play(1, 9, 5, listened = 300), play(1, 9, 40, second = 1, listened = 300)))
        assertEquals(2, summary.count)
        assertEquals(300, summary.longestSeconds)
    }

    @Test
    fun orderOfTheInputDoesNotMatter() {
        val plays = listOf(play(1, 10, 0, listened = 200), play(1, 9, 5, listened = 300), play(1, 9, 10, listened = 300))
        assertEquals(listeningSessions(plays.sortedBy { it.timestamp }), listeningSessions(plays))
    }

    @Test
    fun anOverlappingPlayFromAnotherDeviceBridgesTwoPlays() {
        // 09:00–09:05 and 10:00–10:05 on this device, a podcast 09:03–10:10 on another.
        val plays =
            listOf(
                play(1, 9, 5, listened = 300),
                play(1, 10, 5, listened = 300),
                play(1, 10, 10, listened = 67 * 60),
            )
        val summary = listeningSessions(plays)
        assertEquals(1, summary.count)
        assertEquals(300L + 300L + 67 * 60L, summary.longestSeconds)
    }

    @Test
    fun theLongestSessionCarriesItsStartDay() {
        val plays =
            listOf(
                play(1, 9, 5, listened = 300),
                play(2, 22, 0, listened = 3600),
                play(2, 23, 0, listened = 3000),
            )
        val summary = listeningSessions(plays)
        assertEquals(2, summary.count)
        assertEquals(6600, summary.longestSeconds)
        assertEquals(LocalDate(2026, 12, 2), summary.longestDay)
    }
}
