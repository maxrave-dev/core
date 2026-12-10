package com.maxrave.data.repository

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
