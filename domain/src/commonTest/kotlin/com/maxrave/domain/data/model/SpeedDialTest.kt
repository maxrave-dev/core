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
package com.maxrave.domain.data.model

import com.maxrave.domain.data.model.home.Content
import com.maxrave.domain.data.model.home.HomeItem
import com.maxrave.domain.data.model.home.SPEED_DIAL_SIZE
import com.maxrave.domain.data.model.home.SpeedDialKind
import com.maxrave.domain.data.model.home.SpeedDialPin
import com.maxrave.domain.data.model.home.speedDial
import com.maxrave.domain.data.model.home.toContent
import com.maxrave.domain.data.model.home.toSpeedDialPin
import com.maxrave.domain.data.model.searchResult.songs.Artist
import com.maxrave.domain.data.model.searchResult.songs.Thumbnail
import com.maxrave.domain.data.model.streams.YouTubeWatchEndpoint
import com.maxrave.domain.utils.takeTurns
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class SpeedDialTest {
    private fun card(
        title: String,
        videoId: String? = null,
        playlistId: String? = null,
        browseId: String? = null,
        description: String? = null,
        artists: List<Artist>? = null,
        playEndpoint: YouTubeWatchEndpoint? = null,
    ) = Content(
        album = null,
        artists = artists,
        description = description,
        isExplicit = null,
        playlistId = playlistId,
        browseId = browseId,
        thumbnails = listOf(Thumbnail(226, "https://lh3.googleusercontent.com/$title", 226)),
        title = title,
        videoId = videoId,
        views = null,
        playEndpoint = playEndpoint,
    )

    private fun shelf(
        browseId: String?,
        vararg cards: Content?,
    ) = HomeItem(contents = cards.toList(), title = "Nghe lại", moreEndpoint = browseId?.let { HomeItem.MoreEndpoint(it) })

    private fun pin(
        kind: SpeedDialKind,
        id: String,
    ) = SpeedDialPin(kind, id, title = id)

    @Test
    fun `pins come first and nothing stands there twice`() {
        val dial =
            speedDial(
                shelves =
                    listOf(
                        shelf("FEmusic_mixed_for_you", card("Elsewhere", videoId = "z")),
                        shelf("FEmusic_listen_again", card("A", videoId = "a"), null, card("Liked", playlistId = "VLLM"), card("B", videoId = "b")),
                    ),
                pins = listOf(pin(SpeedDialKind.PLAYLIST, "LM"), pin(SpeedDialKind.LOCAL_PLAYLIST, "7"), pin(SpeedDialKind.SONG, "b")),
                heard = emptyList(),
            )
        assertEquals(listOf("LM", "7", "b", "a"), dial.map { it.pin.id })
        assertEquals(listOf(true, true, true, false), dial.map { it.pinned })
    }

    @Test
    fun `what was heard here fills it when YouTube lists nothing`() {
        val dial = speedDial(listOf(shelf(null, card("A", videoId = "a"))), listOf(pin(SpeedDialKind.SONG, "s")), listOf(pin(SpeedDialKind.SONG, "s"), pin(SpeedDialKind.ARTIST, "UC1")))
        assertEquals(listOf("s", "UC1"), dial.map { it.pin.id })
    }

    @Test
    fun `it holds three pages of nine`() {
        val many = Array<Content?>(40) { card("$it", videoId = "$it") }
        assertEquals(27, SPEED_DIAL_SIZE)
        assertEquals(SPEED_DIAL_SIZE, speedDial(listOf(shelf("FEmusic_listen_again", *many)), emptyList(), emptyList()).size)
    }

    @Test
    fun `a card is what its ids say`() {
        val byline = "Someone • 9.8K views"
        val album = card("Album", browseId = "MPREb_1", artists = listOf(Artist("UC2", "Band")), playEndpoint = YouTubeWatchEndpoint(playlistId = "OLAK5uy_1"))
        assertEquals(SpeedDialKind.SONG, card("Song", videoId = "a", playlistId = "RDAMVMa").toSpeedDialPin()?.kind)
        assertEquals(SpeedDialKind.ARTIST, card("Artist", playlistId = "UC1").toSpeedDialPin()?.kind)
        assertEquals(SpeedDialKind.ARTIST, card("Artist", browseId = "UC1").toSpeedDialPin()?.kind)
        assertEquals(SpeedDialKind.PODCAST, card("Show", browseId = "MPSPPL1").toSpeedDialPin()?.kind)
        assertEquals(SpeedDialKind.ALBUM, album.toSpeedDialPin()?.kind)
        assertEquals("OLAK5uy_1", album.toSpeedDialPin()?.playlistId)
        assertEquals(listOf(Artist(null, "Someone")), card("List", playlistId = "PL1", description = byline).toSpeedDialPin()?.artists)
        assertNull(card("Nothing").toSpeedDialPin())
        assertNull(card("Nothing", videoId = "").toSpeedDialPin())
    }

    @Test
    fun `a pin becomes the card it was`() {
        SpeedDialKind.entries.filterNot { it == SpeedDialKind.LOCAL_PLAYLIST }.forEach { kind ->
            val id =
                when (kind) {
                    SpeedDialKind.ARTIST -> "UC1"
                    SpeedDialKind.PODCAST -> "MPSPPL1"
                    SpeedDialKind.ALBUM -> "MPREb_1"
                    else -> "x"
                }
            assertEquals(pin(kind, id), pin(kind, id).toContent().toSpeedDialPin())
        }
        // Nothing of YouTube's opens a playlist of this app.
        assertNull(pin(SpeedDialKind.LOCAL_PLAYLIST, "7").toContent().toSpeedDialPin())
        // A still of a video is wide, a cover is square: playback tells a video from a song by it.
        val (wide, square) =
            listOf("https://i.ytimg.com/vi/a/hq720.jpg", "https://lh3.googleusercontent.com/a=w226-h226")
                .map { pin(SpeedDialKind.SONG, "a").copy(thumbnail = it).toContent().thumbnails.single() }
        assertEquals(1280 to 720, wide.width to wide.height)
        assertEquals(square.width, square.height)
    }

    @Test
    fun `songs artists and albums take turns`() {
        val songs = List(20) { pin(SpeedDialKind.SONG, "s$it") }
        val artists = List(2) { pin(SpeedDialKind.ARTIST, "UC$it") }
        val albums = List(1) { pin(SpeedDialKind.ALBUM, "MPREb_$it") }
        val heard = takeTurns(songs, artists, albums).map { it.id }
        assertEquals(listOf("s0", "UC0", "s1", "MPREb_0", "s2", "UC1", "s3", "s4"), heard.take(8))
        assertEquals(23, heard.size)
        assertEquals(SPEED_DIAL_SIZE, takeTurns(List(40) { pin(SpeedDialKind.SONG, "s$it") }, artists, albums).size)
    }
}
