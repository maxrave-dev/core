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

package com.maxrave.domain.mediaservice.handler

import com.maxrave.domain.data.entities.NewFormatEntity
import com.maxrave.domain.data.entities.SongEntity
import com.maxrave.domain.data.model.browse.album.Track
import com.maxrave.domain.data.model.mediaService.QueueSource
import com.maxrave.domain.data.model.mediaService.SponsorSkipSegments
import com.maxrave.domain.data.player.GenericCastState
import com.maxrave.domain.data.player.GenericCommandButton
import com.maxrave.domain.data.player.GenericMediaItem
import com.maxrave.domain.data.player.PlayerError
import com.maxrave.domain.mediaservice.player.MediaPlayerInterface
import com.maxrave.domain.utils.isEndlessQueueId
import kotlinx.coroutines.flow.StateFlow

/**
 * Handler interface for managing media playback service operations
 */
interface MediaPlayerHandler {
    // Core player interface
    val player: MediaPlayerInterface

    // State flows
    val simpleMediaState: StateFlow<SimpleMediaState>
    val nowPlaying: StateFlow<GenericMediaItem?>
    val queueData: StateFlow<QueueData?>
    val controlState: StateFlow<ControlState>
    val nowPlayingState: StateFlow<NowPlayingTrackState>
    val sleepTimerState: StateFlow<SleepTimerState>
    val skipSegments: StateFlow<List<SponsorSkipSegments>?>
    val format: StateFlow<NewFormatEntity?>
    val currentSongIndex: StateFlow<Int>
    val castState: StateFlow<GenericCastState>

    // Listeners
    var onUpdateNotification: (List<GenericCommandButton>) -> Unit
    var pushPlayerError: (PlayerError) -> Unit
    var showToast: (ToastType) -> Unit

    // Playback control
    suspend fun onPlayerEvent(playerEvent: PlayerEvent)

    fun toggleRadio()

    fun toggleLike()

    fun like(liked: Boolean)

    fun resetSongAndQueue()

    // Sleep timer
    fun sleepStart(minutes: Int)

    /** Stops at the end of the [count]th song, the one playing now being the first. A song skipped counts. */
    fun sleepAfterSongs(count: Int)

    /** Stops after the last song of the queue: no radio is added to it and Repeat all does not start it over. */
    fun sleepAtQueueEnd()

    fun sleepStop()

    /** The user asked for [videoId] itself, outside [loadMediaItem]: "Skip disliked songs" lets it play. */
    fun onSongChosen(videoId: String)

    /** The user disliked [videoId] by hand: "Skip disliked songs" may now leave it even if they picked it themselves. */
    fun onSongDisliked(videoId: String)

    // Media management
    fun addMediaItem(
        mediaItem: GenericMediaItem,
        playWhenReady: Boolean = true,
    )

    fun clearMediaItems()

    fun addMediaItemList(mediaItemList: List<GenericMediaItem>)

    fun playMediaItemInMediaSource(index: Int)

    fun currentSongIndex(): Int

    // Index of the currently playing item in the current queue data (shuffled or not)
    fun currentOrderIndex(): Int

    fun resetCrossfade()

    // Queue management
    /** Shuffles the local playlist in the queue after [firstRowId], the playlist row already playing. */
    fun shufflePlaylist(firstRowId: Int)

    fun loadMore()

    fun getRelated(videoId: String)

    fun setQueueData(queueData: QueueData.Data)

    fun getCurrentMediaItem(): GenericMediaItem?

    /**
     * Adds [tracks] behind what the user queued, or in front with [next]. An empty queue starts playing them.
     * As [QueueSource.CONTEXT] they go behind the music that plays, as a part of it, and end with it.
     * Returns whether any tracks went in.
     */
    suspend fun addToQueue(
        tracks: List<Track>,
        next: Boolean = false,
        source: QueueSource = QueueSource.QUEUED,
    ): Boolean

    /** False when nothing was removed. [canUndo] controls undo; [all] requires every row to be upcoming and not busy. */
    suspend fun removeFromQueue(
        rowIds: Set<Long>,
        canUndo: Boolean = true,
        all: Boolean = false,
    ): Boolean

    /** False when there was nothing to clear. */
    suspend fun clearQueued(): Boolean

    /** Puts back what the last removal took, as long as the queue is still that one. */
    fun undoQueueRemoval()

    /** Puts those rows right after the playing one, as songs the user queued. */
    suspend fun moveQueueRowsUp(rowIds: Set<Long>): Boolean

    /** False when the move was refused. */
    suspend fun moveQueueRow(
        rowId: Long,
        afterRowId: Long,
    ): Boolean

    /** Another shuffle of what is still to come of the playlist. */
    fun reshuffleQueue()

    fun playQueueRow(rowId: Long)

    fun reset()

    fun loadPlaylistOrAlbum(index: Int? = null)

    fun setCurrentSongIndex(index: Int)

    suspend fun <T> loadMediaItem(
        anyTrack: T,
        type: String,
        index: Int? = null,
    )

    // Playback information
    fun getPlayerDuration(): Long

    fun getProgress(): Long

    fun startProgressUpdate()

    fun stopProgressUpdate()

    fun startBufferedUpdate()

    fun stopBufferedUpdate()

    // Settings
    fun mayBeNormalizeVolume()

    fun mayBeSaveRecentSong(runBlocking: Boolean = false)

    fun mayBeSavePlaybackState()

    fun mayBeRestoreQueue()

    /**
     * Restores the persisted queue and starts playing it.
     *
     * This is the background playback resumption path: a `play` command that arrives with an
     * empty player and no UI attached (a Bluetooth or headset button, a Samsung Routine, the
     * system resumption chip). Unlike [mayBeRestoreQueue] it must end with the player actually
     * playing, and it must get there quickly - see the implementation for why.
     *
     * Returns false when there is nothing to resume.
     */
    suspend fun restoreQueueAndPlay(): Boolean

    // Lifecycle
    fun shouldReleaseOnTaskRemoved(): Boolean

    fun release()
}

/** Plays the queue row a screen drew: by its id, or by its place when it has none. */
fun MediaPlayerHandler.playFromQueue(
    track: Track,
    index: Int,
) {
    if (track.rowId != 0L) playQueueRow(track.rowId) else playMediaItemInMediaSource(index)
}

// State classes and enums - these would need to be defined in domain layer
sealed class RepeatState {
    data object None : RepeatState()

    data object All : RepeatState()

    data object One : RepeatState()
}

sealed class PlayerEvent {
    data object PlayPause : PlayerEvent()

    data object Backward : PlayerEvent()

    data object Forward : PlayerEvent()

    data object Stop : PlayerEvent()

    data object Next : PlayerEvent()

    data object Previous : PlayerEvent()

    /**
     * Always advances to the previous media item, bypassing the 3-second
     * "seek to start of current track" behaviour of [Previous]. Used by UI
     * affordances like the artwork pager swipe.
     */
    data object SkipToPrevious : PlayerEvent()

    data object Shuffle : PlayerEvent()

    data object Repeat : PlayerEvent()

    data class UpdateProgress(
        val newProgress: Float,
    ) : PlayerEvent()

    data object ToggleLike : PlayerEvent()

    data class UpdateVolume(
        val newVolume: Float,
    ) : PlayerEvent()
}

sealed class SimpleMediaState {
    data object Initial : SimpleMediaState()

    data object Ended : SimpleMediaState()

    data class Ready(
        val duration: Long,
    ) : SimpleMediaState()

    data class Loading(
        val bufferedPercentage: Int,
        val duration: Long,
    ) : SimpleMediaState()

    data class Progress(
        val progress: Long,
    ) : SimpleMediaState()

    data class Buffering(
        val position: Long,
    ) : SimpleMediaState()
}

data class ControlState(
    val isPlaying: Boolean,
    val isShuffle: Boolean,
    val repeatState: RepeatState,
    val isLiked: Boolean,
    val isNextAvailable: Boolean,
    val isPreviousAvailable: Boolean,
    val isCrossfading: Boolean,
    val volume: Float, // 0f..1f
)

data class NowPlayingTrackState(
    val mediaItem: GenericMediaItem,
    val track: Track?,
    val songEntity: SongEntity?,
) {
    fun isNotEmpty(): Boolean = this != initial()

    companion object {
        fun initial(): NowPlayingTrackState =
            NowPlayingTrackState(
                mediaItem = GenericMediaItem.EMPTY,
                track = null,
                songEntity = null,
            )
    }
}

/** One of three timers runs at a time: [timeRemaining] minutes, [songsLeft] songs (the playing one included), or [atQueueEnd]. */
data class SleepTimerState(
    val isDone: Boolean,
    val timeRemaining: Int,
    val songsLeft: Int = 0,
    val atQueueEnd: Boolean = false,
    /** Another one for each timer that is set, and 0 while there is none. */
    val id: Int = 0,
)

data class QueueData(
    val queueState: StateSource = StateSource.STATE_CREATED,
    val data: Data = Data(),
) {
    data class Data(
        val listTracks: List<Track> = arrayListOf(),
        val firstPlayedTrack: Track? = null,
        val playlistId: String? = null,
        val playlistName: String? = null,
        val playlistType: PlaylistType? = null,
        val continuation: String? = null,
        /** Null while none of [listTracks] is the one playing, as for a guest in a Listen Together room. */
        val playingRowId: Long? = null,
        val extension: EndlessExtension? = null,
        /** How many songs the last removal took, while it can still be undone. */
        val undoCount: Int = 0,
    ) {
        val playingIndex: Int
            get() = playingRowId?.let { id -> listTracks.indexOfFirst { it.rowId == id } } ?: -1

        val playing: Track? get() = listTracks.getOrNull(playingIndex)

        /** What plays after the current song, in play order. */
        val upcoming: List<Track>
            get() {
                val index = playingIndex
                return if (index < 0) emptyList() else listTracks.subList(index + 1, listTracks.size)
            }

        /** [listTracks] but for the queued song a fade is still leaving: Previous no longer goes back to it. */
        val reachable: List<Track>
            get() {
                val index = playingIndex
                if ((0 until index).none { listTracks[it].queueSource == QueueSource.QUEUED }) return listTracks
                return listTracks.filterIndexed { i, track -> i >= index || track.queueSource != QueueSource.QUEUED }
            }

        /** A radio or mix of its own, not a list Endless queue carried on. */
        val isRadio: Boolean get() = playlistId?.isEndlessQueueId() == true && extension == null

        /** More songs keep coming, so there is no end of the queue to wait for. */
        val neverEnds: Boolean get() = playlistId?.isEndlessQueueId() == true && extension != EndlessExtension.CUT
    }

    enum class StateSource {
        STATE_CREATED,
        STATE_INITIALIZING,
        STATE_INITIALIZED,
        STATE_ERROR,
    }

    fun isLocalPlaylist(): Boolean = this.data.playlistType == PlaylistType.LOCAL_PLAYLIST

    fun isRadio(): Boolean = this.data.playlistType == PlaylistType.RADIO

    /** True for both plain playlists and albums — an album queue is a playlist that knows its origin. */
    fun isPlaylist(): Boolean =
        this.data.playlistType == PlaylistType.PLAYLIST ||
            this.data.playlistType == PlaylistType.ALBUM
}

/** What Endless queue added to a finite list: running from the first request, cut when switched off. */
enum class EndlessExtension {
    RUNNING,
    CUT,
}

enum class PlaylistType {
    PLAYLIST,

    /**
     * A queue loaded from an album. Behaves exactly like [PLAYLIST] everywhere else — it exists so
     * playback can tell that the tracks were sequenced together deliberately, which is what lets
     * crossfade step aside inside an album while still fading into whatever is queued after it.
     */
    ALBUM,
    LOCAL_PLAYLIST,
    RADIO,
}

sealed class ToastType(
    extra: String? = null,
) {
    data object ExplicitContent : ToastType()

    /** Downloaded music only is on and the track asked for is not downloaded. */
    data object NotDownloaded : ToastType()

    data class PlayerError(
        val error: String,
    ) : ToastType(error)

    data class SponsorBlockSkip(
        val category: String,
    ) : ToastType(category)
}