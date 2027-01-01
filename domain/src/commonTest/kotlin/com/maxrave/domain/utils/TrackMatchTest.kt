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

package com.maxrave.domain.utils

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class TrackMatchTest {
    @Test
    fun theOriginalIsNotTheRemix() {
        assertEquals(0f, trackMatchScore("Told You So (Brooks Remix)", listOf("Martin Garrix"), "Told You So", listOf("Martin Garrix", "Jex")))
        assertEquals(
            1f,
            trackMatchScore("Told You So (Brooks Remix)", listOf("Martin Garrix"), "Told You So - Brooks Remix", listOf("Martin Garrix", "Jex", "Brooks")),
        )
    }

    @Test
    fun anotherSongOrAnotherArtistScoresZero() {
        assertEquals(0f, trackMatchScore("Shape of You", listOf("Ed Sheeran"), "Perfect", listOf("Ed Sheeran")))
        assertEquals(0f, trackMatchScore("Shape of You", listOf("Ed Sheeran"), "Shape of You", listOf("Some Cover Band")))
    }

    @Test
    fun featuredArtistsAndAccentsDoNotGetInTheWay() {
        assertEquals(1f, trackMatchScore("Stay With Me (feat. Mary J. Blige)", listOf("Sam Smith"), "Stay With Me", listOf("Sam Smith")))
        assertEquals(1f, trackMatchScore("Chúng Ta Của Hiện Tại", listOf("Sơn Tùng M-TP"), "Chúng Ta Của Hiện Tại", listOf("Sơn Tùng M-TP")))
    }

    @Test
    fun unknownArtistsLeaveTheTitleToDecide() {
        assertTrue(trackMatchScore("Song (Live)", emptyList(), "Song - Live at Wembley", listOf("A")) > 0.6f)
    }
}
