@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package com.maxrave.data.mediaservice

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
import kotlin.time.TimeSource

internal fun createSystemMediaBridge(): SystemMediaBridge = IosSystemMediaBridge()

private class IosSystemMediaBridge : SystemMediaBridge {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val center = MPNowPlayingInfoCenter.defaultCenter()
    private val commands = MPRemoteCommandCenter.sharedCommandCenter()
    private val targets = mutableListOf<Pair<MPRemoteCommand, Any>>()
    private var info = mutableMapOf<Any?, Any?>()
    private var playing = false
    private var artworkUrl: String? = null
    private var lastElapsedPublish: TimeSource.Monotonic.ValueTimeMark? = null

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
            publish()
        }
    }

    override suspend fun loadAndSetArtwork(url: String) {
        val nsUrl = NSURL.URLWithString(url) ?: return
        val data = suspendCancellableCoroutine<NSData?> { continuation ->
            val task = NSURLSession.sharedSession.dataTaskWithURL(nsUrl) { bytes, _, _ ->
                if (continuation.isActive) continuation.resume(bytes)
            }
            continuation.invokeOnCancellation { task.cancel() }
            task.resume()
        } ?: return
        withContext(Dispatchers.Main.immediate) {
            if (artworkUrl != url) return@withContext
            val image = UIImage.imageWithData(data) ?: return@withContext
            info[MPMediaItemPropertyArtwork] = MPMediaItemArtwork(image.size) { image }
            publish()
        }
    }

    override fun updatePlaybackState(isPlaying: Boolean) {
        scope.launch {
            playing = isPlaying
            info[MPNowPlayingInfoPropertyPlaybackRate] = if (isPlaying) 1.0 else 0.0
            publish()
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
    // updateNowPlayingInfo ran, so it rides along here; iOS extrapolates the elapsed time from the
    // rate, so publishing once a second (or when the duration changes) is enough.
    override fun updateElapsedTime(seconds: Double, rate: Double, durationSeconds: Double) {
        scope.launch {
            val durationChanged = durationSeconds > 0 && info[MPMediaItemPropertyPlaybackDuration] != durationSeconds
            val due = lastElapsedPublish?.let { it.elapsedNow().inWholeMilliseconds >= ELAPSED_PUBLISH_MS } ?: true
            if (!durationChanged && !due) return@launch
            if (durationSeconds > 0) info[MPMediaItemPropertyPlaybackDuration] = durationSeconds
            commands.changePlaybackPositionCommand.enabled = durationSeconds > 0
            info[MPNowPlayingInfoPropertyElapsedPlaybackTime] = seconds
            info[MPNowPlayingInfoPropertyPlaybackRate] = if (playing) rate else 0.0
            lastElapsedPublish = TimeSource.Monotonic.markNow()
            publish()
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

    private fun publish() { center.nowPlayingInfo = info.toMap() }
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

private const val ELAPSED_PUBLISH_MS = 1_000L
