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

package com.maxrave.media3.cast

import androidx.media3.common.DeviceInfo
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.Timeline
import androidx.media3.common.util.UnstableApi
import com.maxrave.domain.data.player.GenericMediaItem
import com.maxrave.domain.mediaservice.player.MediaPlayerListener
import com.maxrave.logger.Logger
import com.maxrave.media3.exoplayer.CrossfadeExoPlayerAdapter
import com.maxrave.media3.exoplayer.toMedia3MediaItem
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.simpmusic.cast.currentCastDeviceName
import org.simpmusic.cast.isCastPlaybackFinished
import org.simpmusic.cast.isGoogleCastSessionActive

/**
 * Owns the local ↔ Cast-receiver handoff.
 *
 * The adapter keeps every ExoPlayer at a single-item timeline and simulates the playlist
 * itself, so Media3's default state transfer cannot populate the remote queue. Instead this
 * manager watches the session player's [DeviceInfo]: on remote it snapshots the adapter,
 * silences local playback and pushes a small window of resolved-URL items to the receiver;
 * on return to local it restores the adapter at the last remote position. While remote,
 * the adapter routes transport calls to the session player and playback-start requests to
 * [CrossfadeExoPlayerAdapter.castPlaybackRouter], which lands in [pushQueueWindow].
 */
@UnstableApi
internal class CastHandoffManager(
    private val adapter: CrossfadeExoPlayerAdapter,
    private val sessionPlayer: Player,
    private val resolver: CastStreamResolver,
    private val coroutineScope: CoroutineScope,
) {
    private var isRemote = false

    private var remoteQueue = emptyList<GenericMediaItem>()
    private var pushJob: Job? = null
    private var appendJob: Job? = null
    private var appendingRowId: Long? = null

    /** False from sending a window until the receiver takes it: an end reported in between is the previous track's. */
    private var windowTaken = false
    private var positionPollJob: Job? = null
    private var recoverJob: Job? = null

    @Volatile
    private var lastKnownRemotePositionMs = 0L

    private var retryRowId: Long? = null
    private var retryCount = 0

    /** Consecutive current-track resolve failures while casting; bounds auto-skip so a network outage can't spin the whole queue. */
    private var resolveFailureCount = 0

    private val playerListener =
        object : Player.Listener {
            override fun onDeviceInfoChanged(deviceInfo: DeviceInfo) {
                // A second check besides the device type: only a real Google Cast session hands off here,
                // never a LAN receiver (whose player reports itself local anyway).
                val remote = deviceInfo.playbackType == DeviceInfo.PLAYBACK_TYPE_REMOTE && (isGoogleCastSessionActive() || isRemote)
                if (remote == isRemote) return
                isRemote = remote
                if (remote) onCastConnected() else onCastDisconnected()
            }

            override fun onMediaItemTransition(
                mediaItem: MediaItem?,
                reason: Int,
            ) {
                if (!isRemote || mediaItem == null) return
                windowTaken = true
                onRemoteTransition()
            }

            override fun onIsPlayingChanged(isPlaying: Boolean) {
                if (!isRemote) return
                adapter.notifyRemoteIsPlaying(isPlaying)
            }

            override fun onTimelineChanged(
                timeline: Timeline,
                reason: Int,
            ) {
                syncQueuedAhead()
            }

            override fun onPlaybackStateChanged(playbackState: Int) {
                if (!isRemote) return
                // Media3 reports an exhausted receiver queue as IDLE, not ENDED.
                if (playbackState == Player.STATE_IDLE) {
                    val finished = isCastPlaybackFinished()
                    if (finished && windowTaken && pushJob?.isActive != true) {
                        onReceiverFinished()
                        return
                    }
                    if (!finished) Logger.w(TAG, "Receiver went idle without finishing playback")
                }
                adapter.notifyRemotePlaybackState(playbackState)
            }

            override fun onPlayerError(error: PlaybackException) {
                if (!isRemote) return
                Logger.e(TAG, "Remote playback error: ${error.errorCodeName}")
                recoverFromRemoteError()
            }
        }

    fun start() {
        if (sessionPlayer === adapter.forwardingPlayer) {
            Logger.d(TAG, "Cast unavailable (FOSS build or no GMS) — handoff disabled")
            return
        }
        adapter.castPlaybackRouter = { index, positionMs, playWhenReady ->
            pushQueueWindow(index, positionMs, playWhenReady)
        }
        sessionPlayer.addListener(playerListener)
        adapter.addListener(
            object : MediaPlayerListener {
                override fun onTimelineChanged(
                    list: List<GenericMediaItem>,
                    reason: String,
                ) {
                    syncQueuedAhead()
                }
            },
        )
        Logger.d(TAG, "Cast handoff manager started")
    }

    private fun onReceiverFinished() {
        Logger.w(TAG, "Receiver played its last item, repeat=${adapter.repeatMode} hasNext=${adapter.hasNextMediaItem()}")
        val ended = adapter.currentMediaItem ?: return
        // Post this so the receiver's next "not playing" callback cannot pause the next track.
        coroutineScope.launch {
            if (!isRemote || adapter.currentMediaItem?.rowId != ended.rowId) return@launch
            val endedIndex = adapter.currentMediaItemIndex
            when {
                adapter.repeatMode == Player.REPEAT_MODE_ONE -> pushQueueWindow(endedIndex, 0, true)
                adapter.hasNextMediaItem() -> {
                    adapter.notifyRemoteIsPlaying(true)
                    // Counted from the track that ended, so a Next pressed right now is not added to it.
                    adapter.seekTo(adapter.getNextMediaItemIndex(endedIndex), 0)
                }
                else -> adapter.notifyRemotePlaybackState(Player.STATE_ENDED)
            }
        }
    }

    private fun dropItemsQueuedAhead(next: Int) {
        appendJob?.cancel()
        remoteQueue = remoteQueue.take(next)
        val count = sessionPlayer.mediaItemCount
        if (next < count) sessionPlayer.removeMediaItems(next, count)
    }

    private fun syncQueuedAhead() {
        if (!isRemote) return
        val remoteIndex = sessionPlayer.currentMediaItemIndex
        val current = remoteQueue.getOrNull(remoteIndex) ?: return
        if (current.rowId != adapter.currentMediaItem?.rowId) return
        val next = remoteIndex + 1
        val playlistNext = adapter.currentMediaItemIndex + 1
        if ((next until remoteQueue.size).any {
                adapter.shuffleModeEnabled || remoteQueue[it].rowId != adapter.getMediaItemAt(playlistNext + it - next)?.rowId
            }
        ) {
            dropItemsQueuedAhead(next)
        }
        val upcoming = nextToAppend()
        if (upcoming == null) appendJob?.cancel() else appendNextToRemoteQueue(upcoming)
    }

    private fun nextToAppend(): GenericMediaItem? {
        if (!isRemote || adapter.shuffleModeEnabled) return null
        val remoteIndex = sessionPlayer.currentMediaItemIndex
        if (remoteIndex != remoteQueue.lastIndex) return null
        val row = remoteQueue.getOrNull(remoteIndex) ?: return null
        if (row.rowId != adapter.currentMediaItem?.rowId) return null
        return adapter.getMediaItemAt(adapter.currentMediaItemIndex + 1)
    }

    private fun onCastConnected() {
        // Snapshot BEFORE setCastActive: afterwards the adapter getters route to the receiver.
        val start = adapter.currentMediaItem
        val startIndex = adapter.currentMediaItemIndex
        val startPositionMs = adapter.currentPosition
        val playWhenReady = adapter.isPlaying || adapter.playWhenReady
        val deviceName = currentCastDeviceName()
        Logger.w(TAG, "Cast connected to ${deviceName ?: "unknown"} — handing off index=$startIndex pos=${startPositionMs}ms")
        adapter.setCastActive(sessionPlayer, deviceName)
        lastKnownRemotePositionMs = startPositionMs
        startPositionPolling()
        if (start != null) pushQueueWindow(start, startPositionMs, playWhenReady)
    }

    private fun onCastDisconnected() {
        Logger.w(TAG, "Cast disconnected — resuming locally at ${lastKnownRemotePositionMs}ms")
        stopPositionPolling()
        pushJob?.cancel()
        pushJob = null
        appendJob?.cancel()
        appendJob = null
        recoverJob?.cancel()
        recoverJob = null
        remoteQueue = emptyList()
        appendingRowId = null
        retryRowId = null
        retryCount = 0
        resolveFailureCount = 0
        val resumeIndex = adapter.currentMediaItemIndex
        val resumePositionMs = lastKnownRemotePositionMs
        // Clear remote routing first so the seek below starts the local machinery again;
        // seekTo() resumes with the adapter's playWhenReady, which tracked the remote state.
        adapter.setCastActive(null, null)
        if (resumeIndex >= 0) {
            adapter.seekTo(resumeIndex, resumePositionMs)
        }
    }

    /**
     * Resolve URLs and (re)load the receiver queue starting at [startIndex].
     * With shuffle on, only the current item is pushed. When the receiver finishes the window,
     * the adapter chooses what plays next.
     */
    private fun pushQueueWindow(
        startIndex: Int,
        startPositionMs: Long,
        playWhenReady: Boolean,
    ) {
        val start = adapter.getMediaItemAt(startIndex) ?: return
        pushQueueWindow(start, startPositionMs, playWhenReady)
    }

    private fun pushQueueWindow(
        start: GenericMediaItem,
        startPositionMs: Long,
        playWhenReady: Boolean,
    ) {
        pushJob?.cancel()
        appendJob?.cancel()
        pushJob =
            coroutineScope.launch {
                try {
                    val first = adapter.indexOfRow(start.rowId)
                    if (!isRemote || first < 0) return@launch
                    Logger.d(TAG, "pushQueueWindow start=$first pos=${startPositionMs}ms playWhenReady=$playWhenReady shuffle=${adapter.shuffleModeEnabled}")
                    val end = if (adapter.shuffleModeEnabled) first + 1 else minOf(first + INITIAL_WINDOW_SIZE, adapter.mediaItemCount)
                    val window = (first until end).mapNotNull(adapter::getMediaItemAt)
                    val resolved =
                        window
                            .map { item ->
                                async(Dispatchers.IO) {
                                    resolver.resolve(item.mediaId)?.let { stream ->
                                        item to item.toCastMediaItem(stream)
                                    }
                                }
                            }.awaitAll()
                    val currentIndex = adapter.indexOfRow(start.rowId)
                    if (!isRemote || currentIndex < 0 || adapter.currentMediaItem?.rowId != start.rowId) return@launch
                    if (resolved.firstOrNull() == null) {
                        Logger.e(TAG, "Could not resolve a stream URL for index $currentIndex — skipping ahead")
                        onResolveFailedWhileRemote(currentIndex)
                        return@launch
                    }
                    resolveFailureCount = 0
                    val available = if (adapter.shuffleModeEnabled) resolved.take(1) else resolved
                    val currentWindow = available.withIndex().takeWhile { (offset, pair) ->
                        pair != null && pair.first.rowId == adapter.getMediaItemAt(currentIndex + offset)?.rowId
                    }.map { checkNotNull(it.value) }
                    Logger.d(TAG, "pushQueueWindow: resolved ${currentWindow.size}/${window.size} items")
                    remoteQueue = currentWindow.map { it.first }
                    // REPEAT_ALL would loop this window, not the playlist. The adapter chooses
                    // what follows when the receiver finishes. REPEAT_ONE can loop the current item.
                    // PlayerConstants repeat values match Player.REPEAT_MODE_* 1:1.
                    sessionPlayer.repeatMode =
                        if (adapter.repeatMode == Player.REPEAT_MODE_ONE) Player.REPEAT_MODE_ONE else Player.REPEAT_MODE_OFF
                    windowTaken = false
                    sessionPlayer.setMediaItems(currentWindow.map { it.second }, 0, startPositionMs)
                    sessionPlayer.playWhenReady = playWhenReady
                    sessionPlayer.prepare()
                    val index = adapter.indexOfRow(start.rowId)
                    if (index >= 0) adapter.notifyRemoteTransition(index)
                    syncQueuedAhead()
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Logger.e(TAG, "Pushing queue window failed: ${e.message}", e)
                }
            }
    }

    /**
     * The current track's stream URL could not be resolved while casting. Instead of leaving the
     * receiver idle, advance to the next track — bounded by [MAX_RESOLVE_FAILURES] consecutive
     * misses so a network-wide outage (or REPEAT_ONE on a dead track) can't spin the whole queue.
     * After the cap, surface the end state so the UI doesn't freeze mid-track.
     */
    private fun onResolveFailedWhileRemote(failedIndex: Int) {
        resolveFailureCount++
        if (resolveFailureCount <= MAX_RESOLVE_FAILURES && adapter.hasNextMediaItem()) {
            Logger.w(TAG, "Resolve failed at index $failedIndex ($resolveFailureCount/$MAX_RESOLVE_FAILURES) — skipping to next")
            adapter.seekToNext()
        } else {
            Logger.e(TAG, "Resolve failed at index $failedIndex with no recoverable next — ending remote playback")
            resolveFailureCount = 0
            adapter.notifyRemotePlaybackState(Player.STATE_ENDED)
        }
    }

    private fun onRemoteTransition() {
        // The old window moving on while another one is on its way: the track picked stays picked.
        if (pushJob?.isActive == true) return
        val remoteIndex = sessionPlayer.currentMediaItemIndex
        val row = remoteQueue.getOrNull(remoteIndex) ?: return
        val playlistIndex = adapter.indexOfRow(row.rowId)
        if (playlistIndex < 0) return
        Logger.d(TAG, "onRemoteTransition remoteIndex=$remoteIndex -> playlistIndex=$playlistIndex")
        adapter.notifyRemoteTransition(playlistIndex)
        retryRowId = null
        retryCount = 0
        resolveFailureCount = 0
        syncQueuedAhead()
    }

    private fun appendNextToRemoteQueue(item: GenericMediaItem) {
        if (appendingRowId == item.rowId && appendJob?.isActive == true) return
        appendJob?.cancel()
        appendingRowId = item.rowId
        appendJob =
            coroutineScope.launch {
                try {
                    val stream = withContext(Dispatchers.IO) { resolver.resolve(item.mediaId) } ?: return@launch
                    if (nextToAppend()?.rowId != item.rowId) return@launch
                    remoteQueue = remoteQueue + item
                    sessionPlayer.addMediaItem(item.toCastMediaItem(stream))
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Logger.e(TAG, "Appending next item failed: ${e.message}", e)
                }
            }
    }

    /**
     * Remote 403/expiry recovery: invalidate the cached format, re-resolve and re-push at
     * the last known position. After [MAX_STREAM_RETRIES] the track is skipped instead.
     */
    private fun recoverFromRemoteError() {
        val remoteIndex = sessionPlayer.currentMediaItemIndex
        val item = remoteQueue.getOrNull(remoteIndex) ?: adapter.currentMediaItem ?: return
        val mediaId = item.mediaId
        if (retryRowId != item.rowId) {
            retryRowId = item.rowId
            retryCount = 0
        }
        recoverJob?.cancel()
        recoverJob =
            coroutineScope.launch {
                if (!isRemote || adapter.currentMediaItem?.rowId != item.rowId) return@launch
                if (retryCount < MAX_STREAM_RETRIES) {
                    retryCount++
                    Logger.w(TAG, "Refreshing stream URL for $mediaId (attempt $retryCount/$MAX_STREAM_RETRIES)")
                    withContext(Dispatchers.IO) { resolver.invalidate(mediaId) }
                    // The session can end while invalidate() suspends above; without this re-check the
                    // push below would land a resolved-URL queue on the *local* player and break the
                    // adapter's single-item-timeline invariant.
                    if (!isRemote || adapter.currentMediaItem?.rowId != item.rowId) return@launch
                    val playlistIndex = adapter.indexOfRow(item.rowId)
                    if (playlistIndex >= 0) pushQueueWindow(playlistIndex, lastKnownRemotePositionMs, true)
                } else if (adapter.hasNextMediaItem()) {
                    Logger.w(TAG, "Giving up on $mediaId — skipping to next track")
                    adapter.seekToNext()
                } else {
                    // No retries left and nothing to skip to — surface the end state instead of
                    // leaving the receiver (and the UI) frozen mid-track.
                    Logger.e(TAG, "Giving up on $mediaId — no next track, ending remote playback")
                    adapter.notifyRemotePlaybackState(Player.STATE_ENDED)
                }
            }
    }

    private fun startPositionPolling() {
        positionPollJob?.cancel()
        positionPollJob =
            coroutineScope.launch {
                // The CastPlayer's position resets once the session ends, so the last remote
                // position must be sampled continuously to restore local playback later.
                while (isActive) {
                    // Only sample once the receiver actually holds our queue: until pushQueueWindow
                    // lands, the CastPlayer reports position 0, which would wipe the snapshot taken in
                    // onCastConnected() and resume local playback from the start of the track.
                    if (sessionPlayer.mediaItemCount > 0 && sessionPlayer.playbackState != Player.STATE_IDLE) {
                        lastKnownRemotePositionMs = sessionPlayer.currentPosition
                    }
                    delay(POSITION_POLL_INTERVAL_MS)
                }
            }
    }

    private fun stopPositionPolling() {
        positionPollJob?.cancel()
        positionPollJob = null
    }

    private fun GenericMediaItem.toCastMediaItem(stream: CastStreamResolver.ResolvedStream): MediaItem {
        val base = toMedia3MediaItem()
        return base
            .buildUpon()
            .setUri(stream.url)
            .setMimeType(stream.mimeType)
            .setMediaMetadata(
                base.mediaMetadata
                    .buildUpon()
                    .setMediaType(MediaMetadata.MEDIA_TYPE_MUSIC)
                    .build(),
            ).build()
    }

    companion object {
        private const val TAG = "CastHandoffManager"
        private const val INITIAL_WINDOW_SIZE = 3
        private const val MAX_STREAM_RETRIES = 2
        private const val MAX_RESOLVE_FAILURES = 3
        private const val POSITION_POLL_INTERVAL_MS = 1000L
    }
}
