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

@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package com.maxrave.data.mediaservice

import com.maxrave.data.player.AppUrlSession
import com.maxrave.ktorext.network.AppNetwork
import com.maxrave.ktorext.network.isLocalHost
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import platform.Foundation.*
import platform.MediaPlayer.*
import platform.UIKit.UIImage
import kotlin.coroutines.resume
import kotlin.math.abs
import kotlin.time.DurationUnit
import kotlin.time.TimeSource

internal fun createSystemMediaBridge(): SystemMediaBridge = IosSystemMediaBridge()

private class IosSystemMediaBridge : SystemMediaBridge {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val center = MPNowPlayingInfoCenter.defaultCenter()
    private val commands = MPRemoteCommandCenter.sharedCommandCenter()
    private val targets = mutableListOf<Pair<MPRemoteCommand, Any>>()
    private var info = mutableMapOf<Any?, Any?>()
    private var playing = false
    // The player's speed, from the last elapsed update; the Lock Screen runs its clock at this rate.
    private var speed = 1.0
    private var artworkUrl: String? = null
    private var publishedAt: TimeSource.Monotonic.ValueTimeMark? = null

    override fun initialize(): Boolean = true

    override fun setRemoteCommandListener(listener: SystemRemoteCommandListener) {
        scope.launch {
            fun bind(command: MPRemoteCommand, action: (MPRemoteCommandEvent) -> Unit) {
                val token = command.addTargetWithHandler { event ->
                    if (event != null) action(event)
                    MPRemoteCommandHandlerStatusSuccess
                }
                if (token != null) targets += command to token
            }
            bind(commands.playCommand) { listener.onPlay() }
            bind(commands.pauseCommand) { listener.onPause() }
            bind(commands.togglePlayPauseCommand) { listener.onTogglePlayPause() }
            bind(commands.stopCommand) { listener.onStop() }
            bind(commands.nextTrackCommand) { listener.onNextTrack() }
            bind(commands.previousTrackCommand) { listener.onPreviousTrack() }
            // Skip ±N s would take the places of Next and Previous on the Lock Screen.
            commands.skipForwardCommand.enabled = false
            commands.skipBackwardCommand.enabled = false
            // The favourite button beside the controls (iOS 17.1+), mirroring the app's like.
            commands.likeCommand.localizedTitle = "Favorite"
            commands.likeCommand.localizedShortTitle = "Favorite"
            commands.likeCommand.enabled = true
            bind(commands.likeCommand) { listener.onLike() }
            bind(commands.changePlaybackPositionCommand) {
                (it as? MPChangePlaybackPositionCommandEvent)?.let { event ->
                    listener.onChangePlaybackPosition(event.positionTime)
                }
            }
        }
    }

    override fun updateNowPlayingInfo(info: SystemNowPlayingInfo) {
        scope.launch {
            artworkUrl = info.artworkUrl
            this@IosSystemMediaBridge.info = mutableMapOf(
                MPMediaItemPropertyTitle to info.title,
                MPMediaItemPropertyArtist to info.artist,
                MPMediaItemPropertyAlbumTitle to info.album,
                MPMediaItemPropertyPlaybackDuration to info.durationSeconds,
                MPNowPlayingInfoPropertyElapsedPlaybackTime to info.elapsedTimeSeconds,
                MPNowPlayingInfoPropertyPlaybackRate to if (playing) info.playbackRate else 0.0,
                MPNowPlayingInfoPropertyPlaybackQueueIndex to info.queueIndex,
                MPNowPlayingInfoPropertyPlaybackQueueCount to info.queueCount,
            )
            publish(info.elapsedTimeSeconds)
        }
    }

    override suspend fun loadAndSetArtwork(
        url: String,
        storedFile: String?,
    ) {
        val data =
            storedFile?.let { withContext(Dispatchers.Default) { NSData.dataWithContentsOfFile(it) } }
                ?: downloadArtwork(url)
                ?: return
        withContext(Dispatchers.Main.immediate) {
            if (artworkUrl != url) return@withContext
            val image = UIImage.imageWithData(data) ?: return@withContext
            info[MPMediaItemPropertyArtwork] = MPMediaItemArtwork(image.size) { image }
            publish(systemElapsed())
        }
    }

    private suspend fun downloadArtwork(url: String): NSData? {
        val nsUrl = NSURL.URLWithString(url) ?: return null
        // With "Downloaded music only" on, the artwork comes from the URL cache or not at all.
        val offline = AppNetwork.current.offlineOnly && !isLocalHost(nsUrl.host.orEmpty())
        val request =
            NSURLRequest.requestWithURL(
                nsUrl,
                if (offline) NSURLRequestReturnCacheDataDontLoad else NSURLRequestUseProtocolCachePolicy,
                30.0,
            )
        return suspendCancellableCoroutine { continuation ->
            val task = AppUrlSession.current().dataTaskWithRequest(request) { bytes, _, _ ->
                if (continuation.isActive) continuation.resume(bytes)
            }
            continuation.invokeOnCancellation { task.cancel() }
            task.resume()
        }
    }

    override fun updatePlaybackState(isPlaying: Boolean) {
        scope.launch {
            playing = isPlaying
            val elapsed = systemElapsed()
            info[MPNowPlayingInfoPropertyPlaybackRate] = if (isPlaying) speed else 0.0
            publish(elapsed)
        }
    }

    override fun updateCommandsEnabled(hasNext: Boolean, hasPrevious: Boolean, canSeek: Boolean) {
        scope.launch {
            commands.nextTrackCommand.enabled = hasNext
            commands.previousTrackCommand.enabled = hasPrevious
            commands.changePlaybackPositionCommand.enabled = canSeek
        }
    }

    // Called on every progress tick. The duration is only known once the track has loaded, after
    // updateNowPlayingInfo ran, so it rides along here. iOS runs the elapsed time itself from the last
    // value and the rate, and every publish sends the artwork across processes again, so this publishes
    // only when the system's clock is off: a seek, a stall, a new length or speed.
    override fun updateElapsedTime(seconds: Double, rate: Double, durationSeconds: Double) {
        // Read on the caller's thread; the block below can wait behind a frame on the main thread,
        // and the position has moved on by then.
        val readAt = TimeSource.Monotonic.markNow()
        scope.launch {
            speed = rate
            val publishedRate = if (playing) rate else 0.0
            val position = seconds + readAt.elapsedNow().toDouble(DurationUnit.SECONDS) * publishedRate
            val durationChanged = durationSeconds > 0 && info[MPMediaItemPropertyPlaybackDuration] != durationSeconds
            val rateChanged = info[MPNowPlayingInfoPropertyPlaybackRate] != publishedRate
            if (!durationChanged && !rateChanged && abs(position - systemElapsed()) < ELAPSED_DRIFT_SECONDS) return@launch
            if (durationSeconds > 0) info[MPMediaItemPropertyPlaybackDuration] = durationSeconds
            commands.changePlaybackPositionCommand.enabled = durationSeconds > 0
            info[MPNowPlayingInfoPropertyPlaybackRate] = publishedRate
            publish(position)
        }
    }

    override fun updateLiked(liked: Boolean) {
        scope.launch {
            // `active` arrived in iOS 17.1; older systems show the button without its filled state.
            if (commands.likeCommand.respondsToSelector(NSSelectorFromString("setActive:"))) {
                commands.likeCommand.active = liked
            }
        }
    }

    /** Where the Lock Screen's own clock stands: the last elapsed time sent, run on at the rate sent with it. */
    private fun systemElapsed(): Double {
        val elapsed = info[MPNowPlayingInfoPropertyElapsedPlaybackTime] as? Double ?: 0.0
        val rate = info[MPNowPlayingInfoPropertyPlaybackRate] as? Double ?: 0.0
        return elapsed + (publishedAt?.elapsedNow()?.toDouble(DurationUnit.SECONDS) ?: 0.0) * rate
    }

    private fun publish(elapsedSeconds: Double) {
        info[MPNowPlayingInfoPropertyElapsedPlaybackTime] = elapsedSeconds
        publishedAt = TimeSource.Monotonic.markNow()
        center.nowPlayingInfo = info.toMap()
    }
    override fun clearNowPlayingInfo() { scope.launch { info.clear(); artworkUrl = null; center.nowPlayingInfo = null } }
    override fun release() {
        scope.launch {
            targets.forEach { (command, target) -> command.removeTarget(target) }
            targets.clear()
            center.nowPlayingInfo = null
            scope.cancel()
        }
    }
}

// A whole second let every track keep its own offset of up to a second for its whole length.
private const val ELAPSED_DRIFT_SECONDS = 0.25
