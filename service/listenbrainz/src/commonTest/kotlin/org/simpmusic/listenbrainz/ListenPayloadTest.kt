package org.simpmusic.listenbrainz

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull

class ListenPayloadTest {
    private val track =
        ListenBrainzTrack(
            artist = "Rick Astley",
            track = "Never Gonna Give You Up",
            album = "Whenever You Need Somebody",
            durationSeconds = 213,
            videoId = "lYBUbBu4W08",
        )

    @Test
    fun singleListenCarriesTimestampAndMetadata() {
        val body = listenPayload(track, listenedAtEpochSeconds = 1_700_000_000)!!
        assertEquals("single", body["listen_type"]!!.jsonPrimitive.content)
        val listen = (body["payload"] as JsonArray).single().jsonObject
        assertEquals(1_700_000_000L, listen["listened_at"]!!.jsonPrimitive.long)
        val meta = listen["track_metadata"]!!.jsonObject
        assertEquals("Rick Astley", meta["artist_name"]!!.jsonPrimitive.content)
        assertEquals("Never Gonna Give You Up", meta["track_name"]!!.jsonPrimitive.content)
        assertEquals("Whenever You Need Somebody", meta["release_name"]!!.jsonPrimitive.content)
        val info = meta["additional_info"]!!.jsonObject
        assertEquals(213_000L, info["duration_ms"]!!.jsonPrimitive.long)
        assertEquals("https://music.youtube.com/watch?v=lYBUbBu4W08", info["origin_url"]!!.jsonPrimitive.content)
    }

    @Test
    fun playingNowHasNoTimestamp() {
        val body = listenPayload(track, listenedAtEpochSeconds = null)!!
        assertEquals("playing_now", body["listen_type"]!!.jsonPrimitive.content)
        val listen = (body["payload"] as JsonArray).single().jsonObject
        assertFalse("listened_at" in listen)
    }

    @Test
    fun blankNamesAreNotSent() {
        assertNull(listenPayload(track.copy(artist = " "), 1))
        assertNull(listenPayload(track.copy(track = ""), 1))
    }

    @Test
    fun missingOptionalFieldsAreLeftOut() {
        val listen =
            (listenPayload(ListenBrainzTrack(artist = "A", track = "B"), 1)!!["payload"] as JsonArray)
                .single()
                .jsonObject
        val meta = listen["track_metadata"]!!.jsonObject
        assertFalse("release_name" in meta)
        val info = meta["additional_info"]!!.jsonObject
        assertFalse("duration_ms" in info)
        assertFalse("origin_url" in info)
    }

    @Test
    fun importCarriesEveryUsableListenWithItsOwnTime() {
        val body = importPayload(listOf(track to 100L, track.copy(artist = " ") to 200L, track to 300L))!!
        assertEquals("import", body["listen_type"]!!.jsonPrimitive.content)
        val times = (body["payload"] as JsonArray).map { it.jsonObject["listened_at"]!!.jsonPrimitive.long }
        assertEquals(listOf(100L, 300L), times)
        assertNull(importPayload(listOf(track.copy(track = "") to 1L)))
    }
}
