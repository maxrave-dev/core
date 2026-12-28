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

import com.maxrave.data.search.linkImportArtists
import com.maxrave.data.search.pickLinkImportMatch
import com.maxrave.domain.data.model.browse.album.Track
import com.maxrave.domain.data.model.searchResult.songs.Artist
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** How a track of a Spotify or Apple Music link file is matched to a YouTube Music search result. */
class LinkImportMatchTest {
    @Test
    fun `a whole credit is split into its artists`() {
        assertEquals(listOf("KAROL G", "Judeline", "rusowsky"), linkImportArtists(listOf("KAROL G, Judeline & rusowsky")))
        assertEquals(listOf("Daft Punk", "Pharrell Williams"), linkImportArtists(listOf("Daft Punk", " Pharrell Williams ")))
        assertEquals(emptyList(), linkImportArtists(null))
    }

    @Test
    fun `a credit string matches a result that credits one of its artists`() {
        val result = track("v1", "Some Song", 200, "Judeline")
        val artists = linkImportArtists(listOf("KAROL G, Judeline & rusowsky"))
        assertEquals(result, pickLinkImportMatch("Some Song", artists, 200, listOf(result)))
    }

    @Test
    fun `a remix of the same length is not the original`() {
        val remix = track("remix", "Told You So (Brooks Remix)", 184, "Martin Garrix")
        val original = track("original", "Told You So", 187, "Martin Garrix")
        assertEquals(original, pickLinkImportMatch("Told You So", listOf("Martin Garrix"), 187, listOf(remix, original)))
    }

    @Test
    fun `a result more than three seconds off is rejected`() {
        val longer = track("v1", "Told You So", 191, "Martin Garrix")
        assertNull(pickLinkImportMatch("Told You So", listOf("Martin Garrix"), 187, listOf(longer)))
    }

    @Test
    fun `an unknown length leaves the decision to the title and artist`() {
        val result = track("v1", "One More Time", 320, "Daft Punk")
        assertEquals(result, pickLinkImportMatch("One More Time", listOf("Daft Punk"), 0, listOf(result)))
    }

    @Test
    fun `the same title by another artist is not a match`() {
        val cover = track("v1", "One More Time", 320, "Someone Else")
        assertNull(pickLinkImportMatch("One More Time", listOf("Daft Punk"), 320, listOf(cover)))
    }

    @Test
    fun `equal scores keep YouTube's order`() {
        val first = track("first", "One More Time", 320, "Daft Punk")
        val second = track("second", "One More Time", 321, "Daft Punk")
        assertEquals(first, pickLinkImportMatch("One More Time", listOf("Daft Punk"), 320, listOf(first, second)))
    }

    private fun track(
        videoId: String,
        title: String,
        seconds: Int,
        artist: String,
    ) = Track(
        album = null,
        artists = listOf(Artist(id = null, name = artist)),
        duration = "",
        durationSeconds = seconds,
        isAvailable = true,
        isExplicit = false,
        likeStatus = null,
        thumbnails = null,
        title = title,
        videoId = videoId,
        videoType = null,
        category = null,
        feedbackTokens = null,
        resultType = null,
    )
}
