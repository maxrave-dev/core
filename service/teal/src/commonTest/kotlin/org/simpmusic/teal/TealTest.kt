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

package org.simpmusic.teal

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class TealTest {
    @Test
    fun tidIsThirteenSortableChars() {
        val a = newTid(1_700_000_000_000_000L)
        val b = newTid(1_700_000_000_000_001L)
        assertEquals(13, a.length)
        assertTrue(a.all { it in "234567abcdefghijklmnopqrstuvwxyz" })
        // The first char carries the top bits, which a 53-bit microsecond time keeps below 'j'.
        assertTrue(a[0] in "234567abcdefghij")
        assertTrue(a < b || a.take(11) == b.take(11))
    }

    @Test
    fun isoTimeIsUtc() {
        assertEquals("2026-12-20T00:00:00Z", isoTime(1_797_724_800L))
    }
}
