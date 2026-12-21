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
import com.maxrave.domain.mediaservice.player.MediaPlayerInterface
import com.maxrave.domain.repository.PlaybackPositionRepository
import com.maxrave.domain.utils.MusicVideoType
import com.maxrave.domain.utils.isLive
import com.maxrave.logger.Logger
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlin.concurrent.Volatile
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeSource

private const val TAG = "LongTrackResume"

private val SETTLE = 10.seconds

/** "Resume podcasts and long tracks": saves where one stopped and goes back there when it plays again (#3016). */
internal class LongTrackResume(
    private val player: MediaPlayerInterface,
    private val positions: PlaybackPositionRepository,
) {
    /** The setting, written by a collector in the handler. */
    @Volatile
    var enabled = true

    @Volatile
    private var currentVideoId: String? = null

    /** The position [currentVideoId] still has to go to. */
    @Volatile
    private var pendingMs: Long? = null

    @Volatile
    private var startedAt: TimeSource.Monotonic.ValueTimeMark? = null

    /**
     * A position is not worth a crash. Restoring a backup closes the database and then copies the files,
     * with the music still playing: a save in that time fails, and uncaught it would end the app halfway.
     */
    private val onFailure = CoroutineExceptionHandler { _, error -> Logger.w(TAG, "Position not read or saved: ${error.message}") }

    /** Another track started. Not called for one restored at startup, which goes back to its position by itself. */
    fun onTrackStarted(
        videoId: String,
        scope: CoroutineScope,
    ) {
        currentVideoId = videoId
        pendingMs = null
        startedAt = TimeSource.Monotonic.markNow()
        // A Listen Together room decides the position.
        if (!enabled || player.crossfadeSuppressed) return
        scope.launch(onFailure) {
            val saved = positions.positions.first()[videoId] ?: return@launch
            if (currentVideoId == videoId) pendingMs = saved.positionMs
        }
    }

    /**
     * Goes to the saved position as soon as the track is really playing. On the progress tick rather
     * than when the track changes: a seek sent while a player is still loading reaches the old one.
     */
    fun onTick() {
        val target = pendingMs ?: return
        // Switched off, or a Listen Together room joined, since the track started.
        if (!enabled || player.crossfadeSuppressed) {
            pendingMs = null
            return
        }
        if (player.duration <= 0L || !player.isPlaying) return
        if (player.currentMediaItem?.mediaId?.removePrefix(MERGING_DATA_TYPE.VIDEO) != currentVideoId) return
        pendingMs = null
        Logger.i(TAG, "Resuming $currentVideoId at $target")
        player.seekTo(target)
    }

    /** Whether to save is settled here and now, not once [scope] gets to it: the listener can leave a room in between. */
    fun save(
        song: SongEntity,
        positionMs: Long,
        scope: CoroutineScope,
    ) {
        // Not before the saved position was used, or the first seconds would replace it.
        if (!enabled || song.isLive || pendingMs != null) return
        // A position in a Listen Together room is the room's, not where this listener stopped.
        if (player.crossfadeSuppressed) return
        // Until a new track plays, the player still reports the position of the one before it.
        if (startedAt?.let { it.elapsedNow() < SETTLE } == true) return
        val durationMs = if (song.durationSeconds > 0) song.durationSeconds * 1000L else player.duration
        scope.launch(onFailure) {
            positions.save(
                videoId = song.videoId,
                positionMs = positionMs,
                durationMs = durationMs,
                isPodcast = song.resultType == PODCAST_RESULT_TYPE || MusicVideoType.isPodcast(song.videoType),
            )
        }
    }
}

/** What a track built from a podcast episode carries as its `resultType`. */
private const val PODCAST_RESULT_TYPE = "Podcast"
