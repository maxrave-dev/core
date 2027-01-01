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

package com.maxrave.data.mediaservice

import com.maxrave.domain.data.entities.SongEntity
import com.maxrave.domain.data.model.browse.album.Track
import com.maxrave.domain.data.player.GenericMediaItem
import com.maxrave.domain.data.player.PlayerConstants
import com.maxrave.domain.mediaservice.player.MediaPlayerInterface
import java.lang.reflect.Proxy
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PlaybackHabitsTest {
    private val calls = mutableListOf<String>()
    private var playing = true
    private var state = PlayerConstants.STATE_READY
    private var inRoom = false
    private var currentId = ""
    private var repeatMode = PlayerConstants.REPEAT_MODE_OFF
    private var queueSize = 10

    /** Fail if a playback policy asks for player behavior the tests don't model. */
    private val player =
        Proxy.newProxyInstance(
            MediaPlayerInterface::class.java.classLoader,
            arrayOf(MediaPlayerInterface::class.java),
        ) { _, method, _ ->
            when (method.name) {
                "getPlayWhenReady", "isPlaying" -> playing
                "getPlaybackState" -> state
                "getCrossfadeSuppressed" -> inRoom
                "getCurrentMediaItem" -> GenericMediaItem.EMPTY.copy(mediaId = currentId)
                "getRepeatMode" -> repeatMode
                "getMediaItemCount" -> queueSize
                "play", "pause" -> {
                    calls += method.name
                    playing = method.name == "play"
                    null
                }
                else -> error("Unexpected call: ${method.name}")
            }
        } as MediaPlayerInterface

    @Test
    fun muteFromVolumePausesAndUnmuteResumes() {
        val mute = PauseWhenMuted(player).apply { enabled = true }
        mute.onVolume(muted = false)
        mute.onVolume(muted = true)
        mute.onVolume(muted = true)
        mute.onVolume(muted = false)
        assertEquals(listOf("pause", "play"), calls)
    }

    @Test
    fun onlyItsOwnPauseIsResumed() {
        val mute = PauseWhenMuted(player).apply { enabled = true }
        playing = false
        mute.onVolume(muted = false)
        mute.onVolume(muted = true)
        mute.onVolume(muted = false)
        assertTrue(calls.isEmpty())
    }

    @Test
    fun nothingIsStartedAfterTheQueueEnded() {
        val mute = PauseWhenMuted(player).apply { enabled = true }
        state = PlayerConstants.STATE_ENDED
        mute.onVolume(muted = false)
        mute.onVolume(muted = true)
        mute.onVolume(muted = false)
        assertTrue(calls.isEmpty())
    }

    @Test
    fun alreadyMutedIsNotAChange() {
        val mute = PauseWhenMuted(player).apply { enabled = true }
        mute.onVolume(muted = true)
        assertTrue(calls.isEmpty())
    }

    @Test
    fun playedAgainWhileMutedKeepsPlaying() {
        val mute = PauseWhenMuted(player).apply { enabled = true }
        mute.onVolume(muted = false)
        mute.onVolume(muted = true)
        playing = true
        mute.onPlaying()
        mute.onVolume(muted = false)
        assertEquals(listOf("pause"), calls)
    }

    @Test
    fun dislikedSongIsLeftOnce() {
        val disliked = DislikedSongs(player).apply { enabled = true }
        disliked.started("b", from = "a", following = "c", position = 1)
        assertTrue(disliked.shouldLeave(song("b", "DISLIKE"), 10))
        assertEquals("b", disliked.unheardVideoId)
        assertFalse(disliked.shouldLeave(song("b", "DISLIKE"), 10))
        disliked.started("c", from = "b", position = 2)
        assertNull(disliked.unheardVideoId)
        assertFalse(disliked.shouldLeave(song("c", "INDIFFERENT"), 10))
    }

    @Test
    fun pickedOrGoneBackToPlays() {
        val disliked = DislikedSongs(player).apply { enabled = true }
        disliked.onChosen("b")
        disliked.started("b", from = "a", following = "c", position = 1)
        assertFalse(disliked.shouldLeave(song("b", "DISLIKE"), 10))
        assertFalse(disliked.isUnwanted(song("b", "DISLIKE")))
        // Disliked by hand while it plays: now it goes.
        disliked.onDisliked("b")
        assertTrue(disliked.isUnwanted(song("b", "DISLIKE")))
        assertTrue(disliked.shouldLeave(song("b", "DISLIKE"), 10))
        // Back from c to b.
        disliked.started("c", from = "b", position = 2)
        disliked.started("b", from = "c", following = "c", position = 1)
        assertFalse(disliked.shouldLeave(song("b", "DISLIKE"), 10))
    }

    @Test
    fun theSameSongOnBothSidesIsNotGoingBack() {
        val disliked = DislikedSongs(player).apply { enabled = true }
        disliked.started("a", from = "", following = "b", position = 0)
        disliked.started("b", from = "a", following = "a", position = 1)
        assertTrue(disliked.shouldLeave(song("b", "DISLIKE"), 10))
    }

    @Test
    fun aLateAnswerForTheTrackBeforeLeavesNothing() {
        val disliked = DislikedSongs(player).apply { enabled = true }
        disliked.started("b", from = "a", following = "c", position = 1)
        assertFalse(disliked.shouldLeave(song("a", "DISLIKE"), 10))
    }

    @Test
    fun aQueueOfNothingElseStopsTurning() {
        val disliked = DislikedSongs(player).apply { enabled = true }
        val left =
            listOf("a", "b", "a", "b").withIndex().count { (index, id) ->
                disliked.started(id, from = "x", position = index % 2)
                disliked.shouldLeave(song(id, "DISLIKE"), 2)
            }
        assertEquals(2, left)
    }

    @Test
    fun aRoomIsNeverLeftBehind() {
        inRoom = true
        val disliked = DislikedSongs(player).apply { enabled = true }
        disliked.started("b", from = "a", position = 1)
        assertFalse(disliked.shouldLeave(song("b", "DISLIKE"), 10))
        val mute = PauseWhenMuted(player).apply { enabled = true }
        mute.onVolume(muted = false)
        mute.onVolume(muted = true)
        assertTrue(calls.isEmpty())
    }

    @Test
    fun restoredTrackDoesNotCountWithoutPlayback() {
        val heard = HeardTrack(player)
        playing = false
        heard.onTick()
        assertFalse(heard.onTransition("restored", "restored"))
        assertFalse(heard.onTransition("restored", "next"))
    }

    @Test
    fun eachTrackNeedsItsOwnPlaybackTick() {
        val heard = HeardTrack(player)
        heard.onTick()
        assertTrue(heard.onTransition("a", "b"))
        assertFalse(heard.onTransition("b", "c"))
        heard.onTick()
        assertTrue(heard.onTransition("c", "d"))
    }

    @Test
    fun reloadingTheSameTrackKeepsTheListen() {
        val heard = HeardTrack(player)
        heard.onTick()
        assertFalse(heard.onTransition("a", "a"))
        assertTrue(heard.onTransition("a", "b"))
    }

    @Test
    fun anotherQueueRowOfTheSameSongStartsASeparateListen() {
        val heard = HeardTrack(player)
        heard.onTick()
        assertTrue(heard.onTransition("a", "a", anotherCopy = true))
        assertFalse(heard.onTransition("a", "b"))
    }

    @Test
    fun repeatOneCountsEachPlayOfTheSameTrack() {
        repeatMode = PlayerConstants.REPEAT_MODE_ONE
        val heard = HeardTrack(player)
        heard.onTick()
        assertTrue(heard.onTransition("a", "a"))
        assertFalse(heard.onTransition("a", "a"))
        heard.onTick()
        assertTrue(heard.onTransition("a", "a"))
    }

    @Test
    fun repeatAllCountsEachPassOnlyWhenTheQueueIsOneTrack() {
        repeatMode = PlayerConstants.REPEAT_MODE_ALL
        val heard = HeardTrack(player)
        heard.onTick()
        assertFalse(heard.onTransition("a", "a"))
        queueSize = 1
        assertTrue(heard.onTransition("a", "a"))
    }

    private fun DislikedSongs.started(
        id: String,
        from: String,
        following: String? = null,
        position: Int,
    ) {
        currentId = id
        onTrackChanged(previousVideoId = from, videoId = id, following = following?.let(::track), position = position)
    }

    private fun song(
        id: String,
        likeStatus: String,
    ) = SongEntity(
        videoId = id,
        duration = "3:00",
        durationSeconds = 180,
        isAvailable = true,
        isExplicit = false,
        likeStatus = likeStatus,
        title = id,
        videoType = "",
        category = null,
        resultType = null,
    )

    private fun track(id: String) =
        Track(
            album = null,
            artists = null,
            duration = null,
            durationSeconds = null,
            isAvailable = true,
            isExplicit = false,
            likeStatus = null,
            thumbnails = null,
            title = id,
            videoId = id,
            videoType = null,
            category = null,
            feedbackTokens = null,
            resultType = null,
        )
}
