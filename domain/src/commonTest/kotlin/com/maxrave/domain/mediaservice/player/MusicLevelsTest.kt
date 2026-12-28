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

package com.maxrave.domain.mediaservice.player

import kotlin.math.PI
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class MusicLevelsTest {
    private val sampleRate = 8_000

    /** A tone for each band, a second each, over and over, [loudness] at each second. */
    private fun levels(
        seconds: Int = 10,
        loudness: (Int) -> Float = { 0.6f },
    ): MusicLevels =
        MusicLevels().apply {
            repeat(sampleRate * seconds) { n ->
                val second = n / sampleRate
                val hz = listOf(65, 210, 560, 1_300, 2_800)[second % MUSIC_BANDS]
                add(n * 1_000_000L / sampleRate, loudness(second) * sin(2 * PI * hz * n / sampleRate).toFloat(), sampleRate)
            }
        }

    @Test
    fun theBandThatSoundsLeads() {
        val levels = levels()
        for (band in 0 until MUSIC_BANDS) {
            val told = assertNotNull(levels.at(band * 1_000L + 500L))
            assertEquals(MUSIC_BANDS, told.size)
            assertTrue(told[band] > 0.9f, "band $band: ${told.toList()}")
        }
    }

    @Test
    fun aQuietPassageMovesAsMuch() {
        val levels = levels(seconds = 20, loudness = { if (it < 10) 0.15f else 0.6f })
        assertTrue(assertNotNull(levels.at(500L))[0] > 0.9f)
    }

    @Test
    fun nothingIsToldOfWhatWasNotHeard() {
        assertNull(MusicLevels().at(0L))
        assertNull(levels().at(60_000L))
        assertNull(levels().at(-1L))
        // Heard from the third second on, as after a seek.
        val late = MusicLevels().apply {
            repeat(sampleRate) { n -> add(3_000_000L + n * 1_000_000L / sampleRate, 0.5f, sampleRate) }
        }
        assertNull(late.at(1_000L))
        assertNotNull(late.at(3_500L))
    }

    @Test
    fun whatWasKeptTellsTheSame() {
        val levels = levels()
        val kept = MusicLevels.fromBytes(levels.toBytes())
        for (ms in 0L until 6_000L step 250L) {
            val (before, after) = assertNotNull(levels.at(ms)) to assertNotNull(kept.at(ms))
            for (band in 0 until MUSIC_BANDS) assertEquals(before[band], after[band], 0.02f)
        }
    }
}
