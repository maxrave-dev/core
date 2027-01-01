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

package com.maxrave.data.librarysync

import kotlin.test.Test
import kotlin.test.assertEquals

private const val WEB = "https://lh3.googleusercontent.com/a=w544-h544"
private const val OTHER_WEB = "https://lh3.googleusercontent.com/b=w544-h544"
private const val MINE = "simpmusic-artwork:cover_1.jpg"
private const val THEIRS = "simpmusic-artwork:cover_2.jpg"
private const val OLD_MINE = "file:/data/user/0/app/files/playlist_covers/cover_1.jpg"
private const val OLD_THEIRS = "file:/Users/me/.simpmusic/playlist_covers/cover_2.jpg"
private const val PICKER = "content://media/picker/1"

class CoverAfterTest {
    @Test
    fun theOtherSidesPickWinsWithItsChange() {
        listOf(null, "", WEB, MINE, OLD_MINE, PICKER).forEach { here ->
            assertEquals(THEIRS, coverAfter(here, THEIRS), "here: $here")
            // From a version without the store, kept as it came: that version has to read it again.
            assertEquals(OLD_THEIRS, coverAfter(here, OLD_THEIRS), "here: $here")
        }
    }

    @Test
    fun nothingButAPickTakesAPickedCoverAway() {
        listOf(MINE, OLD_MINE, PICKER).forEach { here ->
            listOf(null, "", WEB, PICKER.replace('1', '2'), "/home/me/a.jpg").forEach { incoming ->
                assertEquals(here, coverAfter(here, incoming), "here: $here, incoming: $incoming")
            }
        }
    }

    @Test
    fun withoutAPickTheOtherSidesWebCoverIsTaken() {
        assertEquals(WEB, coverAfter(null, WEB))
        assertEquals(OTHER_WEB, coverAfter(WEB, OTHER_WEB))
        assertEquals(WEB, coverAfter(WEB, null))
        assertEquals(WEB, coverAfter(WEB, PICKER))
        assertEquals(null, coverAfter(null, PICKER))
    }

    @Test
    fun twoSidesEndWithOneCoverAndStop() {
        // One side answers the other's change with what it kept; the other then has nothing to answer.
        for (here in listOf(MINE, OLD_MINE)) {
            for (incoming in listOf(null, WEB)) {
                val kept = coverAfter(here, incoming)
                assertEquals(here, kept)
                assertEquals(kept, coverAfter(incoming, kept))
            }
        }
    }
}
