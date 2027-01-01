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

import com.maxrave.common.MERGING_DATA_TYPE
import com.maxrave.domain.data.entities.SongEntity
import com.maxrave.domain.data.model.browse.album.Track
import com.maxrave.domain.data.model.mediaService.QueueSource
import com.maxrave.domain.mediaservice.player.MediaPlayerInterface
import com.maxrave.domain.utils.YouTubeLikeStatus
import kotlin.concurrent.Volatile
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeSource

/** Longer than YouTube takes to answer with the rating of a song met for the first time. */
private val UNHEARD = 5.seconds

/**
 * Decides when "Skip disliked songs" leaves a track: the song is disliked on YouTube and it came up
 * by itself. One the user picked, or went back to, plays.
 *
 * The rating is the song row's own `likeStatus`, which SongRepository keeps in step with YouTube, so
 * a song disliked before is known the moment it starts, with no request and no account asked.
 */
internal class DislikedSongs(
    private val player: MediaPlayerInterface,
) {
    /** The setting, written by a collector in the handler. */
    @Volatile
    var enabled = false

    @Volatile
    private var chosenVideoId: String? = null

    /** The track already left, so a second change of its row before the next one starts does not skip twice. */
    @Volatile
    private var leftVideoId: String? = null

    /**
     * The track left before it was really heard, which must not go into the listening history: the
     * player's position can still be the track's before it. One disliked midway was listened to.
     */
    @Volatile
    var unheardVideoId: String? = null
        private set

    @Volatile
    private var startedAt = TimeSource.Monotonic.markNow()

    @Volatile
    private var leftInARow = 0

    /** Where in the queue the last track started. */
    @Volatile
    private var lastPosition = -1

    /** The user tapped this song, or the list it starts. */
    fun onChosen(videoId: String?) {
        chosenVideoId = videoId
    }

    /** Disliked by hand just now: having picked the song no longer keeps it playing. */
    fun onDisliked(videoId: String) {
        if (chosenVideoId == videoId) chosenVideoId = null
    }

    /**
     * [videoId] started, at [position] in the queue, with [following] after it. The listener went back when
     * the queue moved back and [following] is the track they came from.
     */
    fun onTrackChanged(
        previousVideoId: String,
        videoId: String,
        following: Track?,
        position: Int,
    ) {
        val movedBack = position < lastPosition
        lastPosition = position
        leftVideoId = null
        unheardVideoId = null
        startedAt = TimeSource.Monotonic.markNow()
        if (chosenVideoId != videoId) chosenVideoId = null
        if (movedBack && previousVideoId.isNotEmpty() && following?.videoId == previousVideoId) chosenVideoId = videoId
    }

    /** Disliked, not picked by the user, and free to be left: in a Listen Together room nobody leaves a track on their own. */
    fun isUnwanted(song: SongEntity): Boolean =
        enabled && !player.crossfadeSuppressed && song.likeStatus == YouTubeLikeStatus.DISLIKE.name && song.videoId != chosenVideoId

    /** True once per track. False again once a whole queue of [queueSize] has been skipped, or it would turn forever. */
    fun shouldLeave(
        song: SongEntity,
        queueSize: Int,
    ): Boolean {
        // YouTube's answer can land after the player moved on, while the row of the track before is still watched.
        val current = player.currentMediaItem ?: return false
        if (current.mediaId.removePrefix(MERGING_DATA_TYPE.VIDEO) != song.videoId) return false
        if (song.likeStatus != YouTubeLikeStatus.DISLIKE.name || song.videoId == chosenVideoId) {
            leftInARow = 0
            return false
        }
        if (!isUnwanted(song) || leftVideoId == song.videoId) return false
        val counts = current.queueSource != QueueSource.QUEUED
        if (counts && leftInARow >= queueSize) return false
        leftVideoId = song.videoId
        if (startedAt.elapsedNow() < UNHEARD) unheardVideoId = song.videoId
        if (counts) leftInARow++
        return true
    }
}
