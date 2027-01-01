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

package com.maxrave.data.watch

import com.maxrave.data.librarysync.syncJson
import com.maxrave.domain.data.entities.WatchItemEntity
import com.maxrave.domain.data.entities.WatchItemKind
import com.maxrave.domain.data.entities.keeping
import com.maxrave.domain.data.entities.watchItemKey
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class WatchWireTest {
    private fun wire(
        download: Boolean,
        changedAt: Long,
    ) = WatchItemWire(
        key = "FAVORITES",
        kind = "FAVORITES",
        sourceId = "",
        title = "Favorites",
        position = 2,
        shown = true,
        download = download,
        changedAt = changedAt,
        tracks = listOf("a", "b"),
    )

    private fun local(
        download: Boolean,
        changedAt: Long,
    ) = wire(download, changedAt).toEntity().copy(position = 0, tracks = listOf("a"), readyCount = 1, readyBytes = 10)

    @Test
    fun `a download removed on the watch stays removed until the phone changes it again`() {
        assertFalse(wire(download = true, changedAt = 5).toEntity().keeping(local(download = false, changedAt = 9)).download)
        assertTrue(wire(download = true, changedAt = 12).toEntity().keeping(local(download = false, changedAt = 9)).download)
    }

    @Test
    fun `the phone's list replaces the rest and the watch's progress stays`() {
        val merged = wire(download = true, changedAt = 5).toEntity().keeping(local(download = true, changedAt = 5))
        assertEquals(listOf("a", "b"), merged.tracks)
        assertEquals(2, merged.position)
        assertEquals(1, merged.readyCount)
        assertEquals(10, merged.readyBytes)
    }

    @Test
    fun `an item survives the trip`() {
        val item: WatchItemEntity = wire(download = true, changedAt = 5).toEntity()
        val state = PhoneStateWire(version = "2.10.0", items = listOf(item.toWire()), liked = listOf("a"))
        assertEquals(state, syncJson.decodeFromString(syncJson.encodeToString(state)))
    }

    @Test
    fun `there is one Favorites and any number of playlists`() {
        assertEquals("FAVORITES", watchItemKey(WatchItemKind.FAVORITES, "x"))
        assertEquals("SMART", watchItemKey(WatchItemKind.SMART, "50"))
        assertEquals("LOCAL:7", watchItemKey(WatchItemKind.LOCAL, "7"))
    }
}
