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

package org.simpmusic.lyrics

import kotlinx.serialization.json.Json
import org.simpmusic.lyrics.models.response.LrclibObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class LrclibSelectionTest {
    @Test
    fun prefersWordSyncAmongDurationMatches() {
        val plain = record(1, 137f)
        val rich = record(2, 139f, hasWordSync = true)
        assertEquals(rich, selectLrclibLyricsRecord(listOf(plain, rich), 137))
    }

    @Test
    fun wordSyncNeverBypassesDurationTolerance() {
        val outside = record(1, 141f, hasWordSync = true)
        val matching = record(2, 137f)
        assertEquals(matching, selectLrclibLyricsRecord(listOf(outside, matching), 137))
        assertNull(selectLrclibLyricsRecord(listOf(outside), 137))
    }

    @Test
    fun preservesInclusiveThreeSecondBoundary() {
        val plain = record(1, 137f)
        val boundary = record(2, 140f, hasWordSync = true)
        assertEquals(boundary, selectLrclibLyricsRecord(listOf(plain, boundary), 137))
    }

    @Test
    fun remixTitleSkipsTheOriginalOfTheSameLength() {
        // Three seconds apart, inside the length tolerance: only the title tells them apart.
        val original = record(1, 187f).copy(trackName = "Told You So", artistName = "Martin Garrix, Jex")
        val remix = record(2, 185f).copy(trackName = "Told You So (Brooks Remix)", artistName = "Martin Garrix, Jex & Brooks")
        assertEquals(remix, selectLrclibLyricsRecord(listOf(original, remix), 184, "Told You So Brooks Remix", "Martin Garrix"))
        assertNull(selectLrclibLyricsRecord(listOf(original), 184, "Told You So Brooks Remix", "Martin Garrix"))
    }

    @Test
    fun preservesResponseOrderWithinWordSyncMatches() {
        val first = record(2, 139f, hasWordSync = true)
        val closer = record(3, 137f, hasWordSync = true)
        assertEquals(first, selectLrclibLyricsRecord(listOf(record(1, 137f), first, closer), 137))
    }

    @Test
    fun keepsFirstDurationMatchWhenNoWordSyncExists() {
        val firstMatch = record(2, 139f)
        assertEquals(firstMatch, selectLrclibLyricsRecord(listOf(record(1, 200f), firstMatch, record(3, 137f)), 137))
    }

    @Test
    fun unknownDurationStillPrefersWordSync() {
        val rich = record(2, 200f, hasWordSync = true)
        assertEquals(rich, selectLrclibLyricsRecord(listOf(record(1, 137f), rich), null))
    }

    @Test
    fun unknownDurationWithoutWordSyncKeepsFirstResult() {
        val first = record(1, 137f)
        assertEquals(first, selectLrclibLyricsRecord(listOf(first, record(2, 200f)), null))
    }

    @Test
    fun emptyResultsStillReturnNull() {
        assertNull(selectLrclibLyricsRecord(emptyList(), null))
        assertNull(selectLrclibLyricsRecord(emptyList(), 137))
    }

    @Test
    fun decodesTheServerWordSyncFlag() {
        val source =
            """
            {
              "id": 1, "name": "Example", "trackName": "Example", "artistName": "Example",
              "albumName": null, "duration": 137, "instrumental": false,
              "plainLyrics": null, "syncedLyrics": null, "hasWordSync": true
            }
            """.trimIndent()
        assertEquals(true, Json.decodeFromString<LrclibObject>(source).hasWordSync)
    }

    private fun record(
        id: Int,
        duration: Float,
        hasWordSync: Boolean = false,
    ): LrclibObject =
        LrclibObject(
            id = id,
            name = "Example",
            trackName = "Example",
            artistName = "Example",
            albumName = "Example",
            duration = duration,
            instrumental = false,
            plainLyrics = "Example",
            syncedLyrics = "[00:01.00]Example",
            hasWordSync = hasWordSync,
        )
}
