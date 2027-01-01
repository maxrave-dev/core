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

package com.maxrave.data.repository

import com.maxrave.domain.data.entities.analytics.query.ArtistFirstPlay
import com.maxrave.domain.data.entities.analytics.query.SongPlaySample
import com.maxrave.domain.data.model.analytics.ListeningMilestone
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** The listening calendar's day counts and the milestones read off the same plays. */
class ListeningYearBuilderTest {
    private fun play(
        videoId: String,
        day: Int,
        seconds: Long,
    ) = SongPlaySample(videoId, LocalDateTime(2026, 3, day, 20, 0), 200, seconds)

    @Test
    fun `plays are counted per local day`() {
        val year = listeningYearOf(2026, listOf(play("a", 1, 60), play("b", 1, 60), play("a", 2, 60)), emptyList())
        assertEquals(mapOf(LocalDate(2026, 3, 1) to 2, LocalDate(2026, 3, 2) to 1), year.playsByDay)
        assertEquals(3, year.plays)
        assertEquals(2, year.activeDays)
    }

    @Test
    fun `a milestone is dated by the play that passed it`() {
        // 600 minutes a day: 1,000 minutes is passed on the second day.
        val plays = (1..3).map { play("s$it", it, 600L * 60) }
        val minutes = listeningYearOf(2026, plays, emptyList()).milestones.first { it.kind == ListeningMilestone.Kind.MINUTES }
        assertEquals(1_800L, minutes.total)
        assertEquals(1_000L, minutes.reached)
        assertEquals(LocalDate(2026, 3, 2), minutes.reachedOn)
        assertEquals(5_000L, minutes.next)
    }

    @Test
    fun `a song played again does not count twice`() {
        val plays = (1..120).map { play("s${it % 100}", 1 + it / 10, 60) }
        val songs = listeningYearOf(2026, plays, emptyList()).milestones.first { it.kind == ListeningMilestone.Kind.SONGS }
        assertEquals(100L, songs.total)
        assertEquals(100L, songs.reached)
    }

    @Test
    fun `below the first threshold nothing is reached`() {
        val artists = (1..10).map { ArtistFirstPlay("UC$it", LocalDateTime(2026, 1, it, 9, 0)) }
        val milestone = listeningYearOf(2026, emptyList(), artists).milestones.first { it.kind == ListeningMilestone.Kind.ARTISTS }
        assertEquals(10L, milestone.total)
        assertNull(milestone.reached)
        assertNull(milestone.reachedOn)
        assertEquals(50L, milestone.next)
    }
}
