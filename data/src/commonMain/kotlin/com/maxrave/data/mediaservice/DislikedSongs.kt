package com.maxrave.data.mediaservice

import com.maxrave.common.MERGING_DATA_TYPE
import com.maxrave.domain.data.entities.SongEntity
import com.maxrave.domain.data.model.browse.album.Track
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
        if (player.currentMediaItem?.mediaId?.removePrefix(MERGING_DATA_TYPE.VIDEO) != song.videoId) return false
        if (song.likeStatus != YouTubeLikeStatus.DISLIKE.name || song.videoId == chosenVideoId) {
            leftInARow = 0
            return false
        }
        if (!isUnwanted(song) || leftVideoId == song.videoId || leftInARow >= queueSize) return false
        leftVideoId = song.videoId
        if (startedAt.elapsedNow() < UNHEARD) unheardVideoId = song.videoId
        leftInARow++
        return true
    }
}
