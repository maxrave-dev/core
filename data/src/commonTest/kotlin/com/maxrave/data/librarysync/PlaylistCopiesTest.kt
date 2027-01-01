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

import com.maxrave.domain.data.entities.LocalPlaylistEntity
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNull

/**
 * How library sync tells that a playlist the other device sends is one this device already had before
 * the two were paired (same name, same songs), and which copy both devices keep when cleaning up.
 */
class PlaylistCopiesTest {
    @Test
    fun `the same songs match whatever their order or repeats`() {
        assertEquals(songSetKey(listOf("a", "b", "c")), songSetKey(listOf("c", "a", "b", "a")))
    }

    @Test
    fun `a song more, a song less or another song does not match`() {
        val key = songSetKey(listOf("a", "b", "c"))
        assertNotEquals(key, songSetKey(listOf("a", "b")))
        assertNotEquals(key, songSetKey(listOf("a", "b", "c", "d")))
        assertNotEquals(key, songSetKey(listOf("a", "b", "x")))
    }

    @Test
    fun `an empty playlist is never matched by its songs`() {
        assertNull(songSetKey(emptyList()))
    }

    @Test
    fun `every device keeps the copy linked to YouTube, then the smallest syncId`() {
        val plain = LocalPlaylistEntity(id = 1, title = "abcvz", syncId = "b")
        val smallest = LocalPlaylistEntity(id = 9, title = "abcvz", syncId = "a")
        val linked = LocalPlaylistEntity(id = 5, title = "abcvz", syncId = "c", youtubePlaylistId = "PL1")
        val neverSynced = LocalPlaylistEntity(id = 0, title = "abcvz")

        assertEquals(linked, listOf(plain, smallest, linked, neverSynced).sortedWith(keptCopyOrder).first())
        // The same copies listed in another order, as another device's ids would have them.
        assertEquals(smallest, listOf(neverSynced, plain, smallest).sortedWith(keptCopyOrder).first())
    }
}
