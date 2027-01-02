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

import com.maxrave.domain.manager.DataStoreManager
import com.maxrave.domain.mediaservice.player.CastFailure
import com.maxrave.domain.mediaservice.player.OutputSwitcher
import com.maxrave.domain.mediaservice.player.RemoteDevice
import com.maxrave.domain.mediaservice.player.RemoteKind
import com.maxrave.domain.mediaservice.player.RemoteMedia
import com.maxrave.domain.mediaservice.player.RemoteOutputs
import com.maxrave.domain.mediaservice.player.RemoteRenderer
import com.maxrave.domain.mediaservice.handler.MediaPlayerHandler
import com.maxrave.domain.repository.StreamRepository
import com.maxrave.domain.utils.Telemetry
import com.maxrave.logger.Logger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.simpmusic.lancast.CastProxy
import org.simpmusic.lancast.DlnaRenderer
import org.simpmusic.lancast.FcastRenderer
import org.simpmusic.lancast.LanDiscovery
import org.simpmusic.lancast.LanErrors
import org.simpmusic.lancast.LanReceiver
import org.simpmusic.lancast.ProxiedTrack
import org.simpmusic.lancast.PublishedMedia

/**
 * DLNA, Sonos and FCast: looks for receivers while the output sheet is open, and owns the one LAN
 * session (renderer and proxy). Setting [RemoteOutputs.active] is what hands the queue over: each
 * player follows it, as iOS followed the Google Cast session. Stores nothing.
 */
internal class LanCastManager(
    private val streams: StreamRepository,
    private val handler: MediaPlayerHandler,
    private val dataStoreManager: DataStoreManager,
) : OutputSwitcher {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val lock = Mutex()
    private var receivers = emptyMap<String, LanReceiver>()
    private var discoveryJob: Job? = null
    private var wanted = 0
    private var session: Session? = null
    private val backgroundHold = CastBackgroundHold()

    private class Session(
        val renderer: RemoteRenderer,
        val proxy: CastProxy,
        val watcher: Job,
    )

    override fun startDiscovery() {
        wanted++
        if (discoveryJob?.isActive == true) return
        discoveryJob =
            scope.launch {
                while (isActive) {
                    look()
                    delay(REFRESH_MS)
                }
            }
    }

    override suspend fun look() {
        val found = LanDiscovery.scan()
        // A connected receiver stays listed even if it missed this round's answer.
        val connected = session?.renderer?.id
        receivers = found.associateBy { it.id } + receivers.filterKeys { it == connected }
        publishDevices()
    }

    override fun stopDiscovery() {
        wanted = (wanted - 1).coerceAtLeast(0)
        if (wanted == 0) {
            discoveryJob?.cancel()
            discoveryJob = null
        }
    }

    override suspend fun connectLan(deviceId: String): Boolean = connectLan(deviceId, fromGoogle = false) != null

    private suspend fun connectLan(deviceId: String, fromGoogle: Boolean): RemoteRenderer? =
        lock.withLock {
            val receiver = receivers[deviceId] ?: return@withLock null
            val wasPlayingLocally =
                !fromGoogle && withContext(Dispatchers.Main) {
                    val player = handler.player
                    RemoteOutputs.active.value == null && !handler.castState.value.isRemote &&
                        player.currentMediaItem != null && (player.isPlaying || player.playWhenReady)
                }
            endSession()
            val proxy = CastProxy(receiver.peers, receiver.host)
            if (runCatching { proxy.start() }.onFailure { Logger.w(TAG, "proxy failed: ${it.message}") }.isFailure) return@withLock null
            val streamPublished = MutableStateFlow(false)
            val publish: suspend (RemoteMedia) -> PublishedMedia? = publish@{ media ->
                val preferredAudioLanguage = dataStoreManager.preferredAudioLanguage.first()
                val stream = streams.getCastStream(media.videoId, preferredAudioLanguage = preferredAudioLanguage) ?: return@publish null
                val track =
                    ProxiedTrack(stream.url, stream.mimeType, stream.contentLength) {
                        // The receiver has read part of this file: only the same itag and length will do.
                        streams
                            .getCastStream(media.videoId, stream.itag, preferredAudioLanguage)
                            ?.takeIf { it.contentLength == stream.contentLength }
                            ?.url
                    }
                PublishedMedia(proxy.publish(track), stream.mimeType, stream.durationMs).also {
                    streamPublished.value = true
                }
            }
            val transport: RemoteRenderer =
                if (receiver.kind == RemoteKind.FCAST) FcastRenderer(receiver, scope, publish) else DlnaRenderer(receiver, scope, publish)
            val renderer =
                object : RemoteRenderer by transport {
                    // After the receiver has a stream, a later track failure uses normal handback.
                    override val resumeLocalOnError: Boolean
                        get() = wasPlayingLocally && !streamPublished.value && status.value.error == LanErrors.NO_STREAM
                }
            // Without it a receiver that never played looks the same as one the user switched off later.
            val hasPlayed = MutableStateFlow(false)

            fun count(result: String) =
                Telemetry.event("lan_cast", "kind" to receiver.kind.name.lowercase(), "result" to result, "has_played" to hasPlayed.value.toString())

            val watcher =
                scope.launch {
                    renderer.status.collect { status ->
                        // Told to play it says so at once, and buffers until the receiver itself has answered.
                        if (status.playing && !status.buffering) hasPlayed.value = true
                        val error = status.error ?: return@collect
                        val failure =
                            when (error) {
                                LanErrors.INCOMPATIBLE -> CastFailure.INCOMPATIBLE
                                LanErrors.NO_STREAM -> CastFailure.NO_COMPATIBLE_STREAM
                                else -> CastFailure.UNREACHABLE
                            }
                        RemoteOutputs.failures.tryEmit(failure)
                        count(failure.name.lowercase())
                        disconnectLan()
                    }
                }
            session = Session(renderer, proxy, watcher)
            backgroundHold.begin {
                RemoteOutputs.failures.tryEmit(CastFailure.ENDED_IN_BACKGROUND)
                count(CastFailure.ENDED_IN_BACKGROUND.name.lowercase())
                RemoteOutputs.handBackPaused = true
                // The proxy stops serving here, before iOS gets its time back; the rest follows.
                proxy.closeNow()
                scope.launch { disconnectLan() }
            }
            Logger.i(TAG, "casting to ${receiver.kind} ${receiver.name}")
            count("started")
            RemoteOutputs.active.value = renderer
            publishDevices()
            renderer
        }

    override fun switchToLan(
        deviceId: String,
        leaveGoogle: (() -> Unit)?,
    ) {
        scope.launch {
            var resume = false
            if (leaveGoogle != null) {
                val player = handler.player
                val positionMs =
                    withContext(Dispatchers.Main) {
                        resume = player.isPlaying || player.playWhenReady
                        player.currentPosition.also {
                            player.pause()
                            leaveGoogle()
                        }
                    }
                // Back on this device, paused: the handback knows only the last polled position.
                val handedBack = withTimeoutOrNull(GOOGLE_HANDBACK_MS) { handler.castState.first { !it.isRemote } } != null
                if (!handedBack) {
                    // Google Cast still has the queue: a LAN session now would fight it for the routing.
                    Logger.w(TAG, "Google Cast did not hand back, LAN switch dropped")
                    RemoteOutputs.failures.tryEmit(CastFailure.UNREACHABLE)
                    return@launch
                }
                withContext(Dispatchers.Main) { player.seekTo(positionMs) }
            }
            val renderer = connectLan(deviceId, fromGoogle = leaveGoogle != null)
            if (renderer == null) {
                RemoteOutputs.failures.tryEmit(CastFailure.UNREACHABLE)
                return@launch
            }
            if (resume) {
                withContext(Dispatchers.Main) {
                    if (RemoteOutputs.active.value === renderer && renderer.status.value.error == null) handler.player.play()
                }
            }
        }
    }

    override suspend fun disconnectLan() {
        lock.withLock { endSession() }
        publishDevices()
    }

    // NonCancellable: the watcher ends the session it belongs to, and cancels itself doing so.
    private suspend fun endSession() =
        withContext(NonCancellable) {
            val ending = session ?: return@withContext
            session = null
            try {
                ending.watcher.cancel()
                // The receiver is stopped first, so it is silent before the track resumes here; its last
                // status (position, playing or not) is left in place for the players to hand back from.
                // Bounded: a receiver that does not answer must not hold the handback up.
                withTimeoutOrNull(STOP_TIMEOUT_MS) { runCatching { ending.renderer.stop() } }
                if (RemoteOutputs.active.value === ending.renderer) RemoteOutputs.active.value = null
                ending.proxy.close()
            } finally {
                // Only now: on iOS this gives the background time back, after the Stop and the close.
                backgroundHold.end()
            }
        }

    private fun publishDevices() {
        val connected = session?.renderer?.id
        RemoteOutputs.lanDevices.value =
            receivers.values
                .map { RemoteDevice(it.id, it.name, it.kind, it.id == connected) }
                .sortedBy { it.name.lowercase() }
    }

    private companion object {
        const val TAG = "LanCast"
        const val REFRESH_MS = 15_000L
        const val GOOGLE_HANDBACK_MS = 8_000L
        const val STOP_TIMEOUT_MS = 4_000L
    }
}
