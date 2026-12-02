package com.maxrave.media3.service.callback

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class VoiceSearchQueryTest {
    @Test
    fun `empty or blank voice request resolves to ResumeOrDefault`() {
        assertEquals(
            VoiceSearchPlan.ResumeOrDefault,
            VoiceSearchQuery.plan(VoiceSearchRequest(rawQuery = null)),
        )
        assertEquals(
            VoiceSearchPlan.ResumeOrDefault,
            VoiceSearchQuery.plan(VoiceSearchRequest(rawQuery = "   ", artist = " ")),
        )
    }

    @Test
    fun `unstructured spoken song query resolves to SongQuery`() {
        assertEquals(
            VoiceSearchPlan.SongQuery("In The End Linkin Park"),
            VoiceSearchQuery.plan(VoiceSearchRequest(rawQuery = "  In The End Linkin Park  ")),
        )
    }

    @Test
    fun `structured audio extras combine title and artist without duplicating artist`() {
        assertEquals(
            VoiceSearchPlan.SongQuery("In The End Linkin Park"),
            VoiceSearchQuery.plan(
                VoiceSearchRequest(
                    rawQuery = "In The End by Linkin Park",
                    mediaFocus = VoiceSearchQuery.FOCUS_AUDIO,
                    title = "In The End",
                    artist = "Linkin Park",
                ),
            ),
        )
        assertEquals(
            VoiceSearchPlan.SongQuery("Linkin Park - In The End"),
            VoiceSearchQuery.plan(
                VoiceSearchRequest(
                    rawQuery = "Linkin Park - In The End",
                    mediaFocus = VoiceSearchQuery.FOCUS_AUDIO,
                    title = "Linkin Park - In The End",
                    artist = "Linkin Park",
                ),
            ),
        )
    }

    @Test
    fun `structured artist and album focus resolve cleanly`() {
        assertEquals(
            VoiceSearchPlan.SongQuery("Linkin Park"),
            VoiceSearchQuery.plan(
                VoiceSearchRequest(
                    rawQuery = "Linkin Park",
                    mediaFocus = VoiceSearchQuery.FOCUS_ARTIST,
                    artist = "Linkin Park",
                ),
            ),
        )
        assertEquals(
            VoiceSearchPlan.SongQuery("Hybrid Theory Linkin Park"),
            VoiceSearchQuery.plan(
                VoiceSearchRequest(
                    rawQuery = "Hybrid Theory by Linkin Park",
                    mediaFocus = VoiceSearchQuery.FOCUS_ALBUM,
                    album = "Hybrid Theory",
                    artist = "Linkin Park",
                ),
            ),
        )
    }

    @Test
    fun `playlist focus or playlist extra resolves to Playlist plan with fallback query`() {
        assertEquals(
            VoiceSearchPlan.Playlist(name = "Chill Vibes", fallbackQuery = "play Chill Vibes"),
            VoiceSearchQuery.plan(
                VoiceSearchRequest(
                    rawQuery = "play Chill Vibes",
                    mediaFocus = VoiceSearchQuery.FOCUS_PLAYLIST,
                    playlist = "Chill Vibes",
                ),
            ),
        )
        assertEquals(
            VoiceSearchPlan.Playlist(name = "Road Trip", fallbackQuery = "Road Trip"),
            VoiceSearchQuery.plan(
                VoiceSearchRequest(
                    rawQuery = "Road Trip",
                    mediaFocus = VoiceSearchQuery.FOCUS_PLAYLIST,
                ),
            ),
        )
    }

    @Test
    fun `matchLocalPlaylist prefers exact case-insensitive match and handles spoken phrases`() {
        val playlists =
            listOf(
                1L to "Chill",
                2L to "Chill Vibes",
                3L to "Workout Mix",
            )

        assertEquals(1L, VoiceSearchQuery.matchLocalPlaylist("  chill  ", playlists))
        assertEquals(2L, VoiceSearchQuery.matchLocalPlaylist("my chill vibes playlist", playlists))
        assertEquals(3L, VoiceSearchQuery.matchLocalPlaylist("workout", playlists))
        assertNull(VoiceSearchQuery.matchLocalPlaylist("Classical Piano", playlists))
        assertNull(VoiceSearchQuery.matchLocalPlaylist("   ", playlists))
    }
}
