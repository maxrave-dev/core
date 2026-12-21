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

package com.maxrave.media3.lancast

import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import com.maxrave.domain.data.player.PlayerConstants
import com.maxrave.domain.mediaservice.player.RemoteOutputs
import com.maxrave.domain.mediaservice.player.RemoteRenderer
import com.maxrave.domain.mediaservice.player.RemoteStatus
import com.maxrave.domain.mediaservice.player.toRemoteMedia
import com.maxrave.logger.Logger
import com.maxrave.media3.exoplayer.CrossfadeExoPlayerAdapter
import com.maxrave.media3.exoplayer.toMedia3MediaItem
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/**
 * Android's side of a LAN cast (DLNA, Sonos, FCast). Follows [RemoteOutputs.active] the way
 * CastHandoffManager follows a Google Cast session: the adapter routes transport to
 * [RemoteRendererPlayer] and every track start to [load], the queue stays in the adapter, and the
 * session's delegate is the remote player so the notification and foreground hold. Leaving hands the
 * queue back at the receiver's position, playing or paused as it was.
 */
@UnstableApi
internal class LanCastHandoff(
    private val adapter: CrossfadeExoPlayerAdapter,
    private val scope: CoroutineScope,
) {
    private var renderer: RemoteRenderer? = null
    private var player: RemoteRendererPlayer? = null
    private var previousRouter: ((Int, Long, Boolean) -> Unit)? = null
    private var statusJob: Job? = null
    private var loadJob: Job? = null
    private var endHandled = false

    // Where the track is, as last confirmed: the handoff position until the receiver reports one, so a
    // receiver that refuses the track hands it back where it was, not at 0.
    private var knownPositionMs = 0L

    // While a track is being handed over, the receiver's status still describes the one before.
    private var loading = false

    fun start() {
        scope.launch {
            RemoteOutputs.active.collect { next ->
                val lan = next?.takeIf { it.kind.isLan }
                if (lan === renderer) return@collect
                if (renderer != null) leave()
                if (lan != null) enter(lan)
            }
        }
    }

    private fun enter(target: RemoteRenderer) {
        // Snapshot before setCastActive: afterwards the adapter's getters read the receiver.
        val index = adapter.currentMediaItemIndex
        val positionMs = adapter.currentPosition
        val playWhenReady = adapter.isPlaying || adapter.playWhenReady
        val remotePlayer = RemoteRendererPlayer(target, scope) { seekPositionMs ->
            if (renderer === target) adapter.notifyRemoteSeek(seekPositionMs)
        }
        remotePlayer.onPlayAfterEnd = { load(adapter.currentMediaItemIndex, 0, true) }
        renderer = target
        player = remotePlayer
        knownPositionMs = positionMs
        Logger.w(TAG, "LAN cast to ${target.name}, handing off index=$index at ${positionMs}ms")
        adapter.setCastActive(remotePlayer, target.name)
        previousRouter = adapter.castPlaybackRouter
        adapter.castPlaybackRouter = { i, ms, play -> load(i, ms, play) }
        adapter.forwardingPlayer.swapDelegate(remotePlayer)
        statusJob = scope.launch { target.status.collect { onStatus(target, it) } }
        if (index >= 0) load(index, positionMs, playWhenReady)
    }

    private fun load(
        index: Int,
        positionMs: Long,
        playWhenReady: Boolean,
    ) {
        val target = renderer ?: return
        val item = adapter.getMediaItemAt(index) ?: return
        endHandled = false
        player?.ended = false
        knownPositionMs = positionMs
        player?.setItem(item.toMedia3MediaItem())
        player?.update(RemoteStatus(buffering = true, positionMs = positionMs))
        adapter.forwardingPlayer.notifyMediaItemChanged()
        // A newer track replaces one still being looked up.
        loadJob?.cancel()
        loading = true
        loadJob =
            scope.launch {
                target.load(item.toRemoteMedia(), positionMs, playWhenReady)
                loading = false
                onStatus(target, target.status.value)
            }
    }

    private fun onStatus(
        target: RemoteRenderer,
        status: RemoteStatus,
    ) {
        if (target !== renderer) return
        if (status.error != null) {
            if (!target.resumeLocalOnError) reportPlaying(false)
            return
        }
        if (loading) return
        player?.update(status)
        knownPositionMs = status.positionMs
        if (status.finished) {
            if (endHandled) return
            endHandled = true
            // Played to its end: the queue moves on playing, whatever the receiver now reports.
            when {
                adapter.repeatMode == PlayerConstants.REPEAT_MODE_ONE -> load(adapter.currentMediaItemIndex, 0, true)
                adapter.hasNextMediaItem() -> {
                    reportPlaying(true)
                    adapter.seekToNext()
                }
                else -> {
                    player?.ended = true
                    reportPlaying(false)
                    adapter.notifyRemotePlaybackState(Player.STATE_ENDED)
                    lastState = Player.STATE_ENDED
                }
            }
            return
        }
        if (!status.buffering) reportPlaying(status.playing)
        val state = if (status.buffering) Player.STATE_BUFFERING else Player.STATE_READY
        // Only changes: the handler restarts its progress job on every report, and the receiver is
        // polled every second.
        if (state != lastState) {
            lastState = state
            adapter.notifyRemotePlaybackState(state)
        }
    }

    private var lastPlaying: Boolean? = null
    private var lastState: Int? = null

    private fun reportPlaying(playing: Boolean) {
        if (playing == lastPlaying) return
        lastPlaying = playing
        adapter.notifyRemoteIsPlaying(playing)
    }

    private fun leave() {
        val handBackPaused = RemoteOutputs.handBackPaused
        RemoteOutputs.handBackPaused = false
        val resumeLocalOnError = renderer?.resumeLocalOnError == true
        val positionMs = knownPositionMs
        statusJob?.cancel()
        statusJob = null
        loadJob?.cancel()
        loadJob = null
        loading = false
        lastPlaying = null
        lastState = null
        adapter.castPlaybackRouter = previousRouter
        // Clear remote routing first so the seek below starts the local machinery again; it resumes
        // with the adapter's playWhenReady, which tracked the receiver.
        when {
            handBackPaused -> reportPlaying(false)
            resumeLocalOnError -> reportPlaying(true)
            // The switcher can clear the route before this player observes the failure.
            renderer?.status?.value?.error != null && adapter.playWhenReady -> reportPlaying(false)
        }
        adapter.setCastActive(null, null)
        adapter.restoreLocalDelegate()
        renderer = null
        player = null
        val index = adapter.currentMediaItemIndex
        Logger.w(TAG, "LAN cast ended, resuming here at ${positionMs}ms")
        if (index >= 0) adapter.seekTo(index, positionMs)
    }

    private companion object {
        const val TAG = "LanCast"
    }
}
