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

package com.maxrave.domain.data.model.blocked

import com.maxrave.domain.data.model.home.Content
import com.maxrave.domain.data.model.home.HomeItem
import com.maxrave.domain.data.model.searchResult.songs.Artist
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class BlockedContentTest {
    private val blocked =
        BlockedContent(
            songs = listOf(BlockedSong("song1", "Blocked song")),
            artists = listOf(BlockedArtist("UC1", "Nova"), BlockedArtist(null, "No Channel")),
        )

    @Test
    fun artistIsMatchedByChannel() {
        assertTrue(blocked.blocksArtist("UC1", "Nova (renamed)"))
        // Another artist who happens to share the name.
        assertFalse(blocked.blocksArtist("UC2", "Nova"))
    }

    @Test
    fun nameCountsWhereOneSideHasNoChannel() {
        assertTrue(blocked.blocksArtist(null, " nova "))
        assertTrue(blocked.blocksArtist("", "NOVA"))
        assertTrue(blocked.blocksArtist("UC9", "no channel"))
        assertFalse(blocked.blocksArtist(null, "Somebody else"))
    }

    @Test
    fun oneBlockedArtistIsEnough() {
        assertTrue(blocked.blocks("other", listOf(Artist("UC5", "Guest"), Artist("UC1", "Nova"))))
        assertTrue(blocked.blocks("song1", null))
        assertFalse(blocked.blocks("other", listOf(Artist("UC5", "Guest"))))
        assertFalse(blocked.blocks(null, null))
    }

    @Test
    fun homeLosesCardsAndEmptyShelves() {
        val home =
            listOf(
                HomeItem(listOf(card("a", videoId = "song1"), card("b", videoId = "v2")), "Mixed"),
                HomeItem(listOf(card("Nova", browseId = "UC1")), "Artists"),
                HomeItem(listOf(card("c", videoId = "v3")), "Nova", channelId = "UC1"),
                HomeItem(listOf(card("d", videoId = "v4")), "Untouched"),
            )
        val left = home.withoutBlocked(blocked)
        assertEquals(listOf("Mixed", "Untouched"), left.map { it.title })
        assertEquals(listOf("b"), left.first().contents.map { it?.title })
        assertEquals(home, home.withoutBlocked(BlockedContent()))
    }

    private fun card(
        title: String,
        videoId: String? = null,
        browseId: String? = null,
    ) = Content(
        album = null,
        artists = null,
        description = null,
        isExplicit = null,
        playlistId = null,
        browseId = browseId,
        thumbnails = emptyList(),
        title = title,
        videoId = videoId,
        views = null,
    )
}
