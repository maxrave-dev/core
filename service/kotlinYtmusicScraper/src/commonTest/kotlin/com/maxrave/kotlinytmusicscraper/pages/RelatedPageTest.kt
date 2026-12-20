package com.maxrave.kotlinytmusicscraper.pages

import com.maxrave.kotlinytmusicscraper.models.Artist
import com.maxrave.kotlinytmusicscraper.models.BrowseEndpoint
import com.maxrave.kotlinytmusicscraper.models.MusicTwoRowItemRenderer
import com.maxrave.kotlinytmusicscraper.models.NavigationEndpoint
import com.maxrave.kotlinytmusicscraper.models.Run
import com.maxrave.kotlinytmusicscraper.models.Runs
import com.maxrave.kotlinytmusicscraper.models.SongItem
import com.maxrave.kotlinytmusicscraper.models.Thumbnail
import com.maxrave.kotlinytmusicscraper.models.ThumbnailRenderer
import com.maxrave.kotlinytmusicscraper.models.Thumbnails
import com.maxrave.kotlinytmusicscraper.models.WatchEndpoint
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class RelatedPageTest {
    @Test
    fun `uses the linked artist group when the song label differs from the caller locale`() {
        val artists =
            parseArtists(
                Run("Bài hát", null),
                separator,
                linkedRun("Mike Williams", "UCartist1"),
                Run(" & ", null),
                linkedRun("ARTY", "UCartist2"),
                separator,
                linkedRun("Album", "MPREalbum"),
            )

        assertEquals(
            listOf(Artist(name = "Mike Williams", id = "UCartist1"), Artist(name = "ARTY", id = "UCartist2")),
            artists,
        )
    }

    @Test
    fun `keeps a plain artist after a recognized song label`() {
        assertEquals(listOf(Artist(name = "Artist", id = null)), parseArtists(Run("Song", null), separator, Run("Artist", null)))
    }

    @Test
    fun `keeps the first credit group when later fields are album and play count`() {
        val artist = Run("Artist", null)
        val album = listOf(separator, linkedRun("Album", "MPREalbum"), separator, Run("1M plays", null))
        assertEquals(listOf(Artist(name = "Artist", id = null)), parseArtists(artist, *album.toTypedArray()))
        assertEquals(
            listOf(Artist(name = "Song", id = "UCartist")),
            parseArtists(linkedRun("Song", "UCartist"), *album.toTypedArray()),
        )
    }

    @Test
    fun `skips a row when the subtitle is only the known song label`() {
        assertNull(parseSong(Run("Song", null)))
    }

    private val separator = Run(" • ", null)

    private fun linkedRun(text: String, browseId: String) =
        Run(text, NavigationEndpoint(browseEndpoint = BrowseEndpoint(browseId)))

    private fun parseArtists(vararg runs: Run): List<Artist> = assertNotNull(parseSong(*runs)).artists

    private fun parseSong(vararg runs: Run): SongItem? {
        val renderer =
            MusicTwoRowItemRenderer(
                title = Runs(listOf(Run("Track", null))),
                subtitle = Runs(runs.toList()),
                menu = null,
                thumbnailRenderer =
                    ThumbnailRenderer(
                        musicThumbnailRenderer =
                            ThumbnailRenderer.MusicThumbnailRenderer(
                                thumbnail = Thumbnails(listOf(Thumbnail("https://example.com/cover.jpg", 120, 120))),
                                thumbnailCrop = null,
                                thumbnailScale = null,
                            ),
                        musicAnimatedThumbnailRenderer = null,
                        croppedSquareThumbnailRenderer = null,
                    ),
                navigationEndpoint = NavigationEndpoint(watchEndpoint = WatchEndpoint(videoId = "track")),
                thumbnailOverlay = null,
            )
        return RelatedPage.fromMusicTwoRowItemRenderer(renderer) as? SongItem
    }
}
