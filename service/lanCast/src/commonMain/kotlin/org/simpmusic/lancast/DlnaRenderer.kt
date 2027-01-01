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

package org.simpmusic.lancast

import com.maxrave.domain.mediaservice.player.RemoteKind
import com.maxrave.domain.mediaservice.player.RemoteMedia
import com.maxrave.domain.mediaservice.player.RemoteRenderer
import com.maxrave.domain.mediaservice.player.RemoteStatus
import com.maxrave.logger.Logger
import io.ktor.http.Url
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlin.concurrent.Volatile

/** What a LAN session's [RemoteStatus.error] holds. */
object LanErrors {
    const val NO_STREAM = "no_stream"
    const val UNREACHABLE = "unreachable"
    const val INCOMPATIBLE = "incompatible"
}

/** The audio a receiver should fetch: a link on the session's cast proxy. */
data class PublishedMedia(
    val url: String,
    val mimeType: String,
    val durationMs: Long,
)

/**
 * DLNA and Sonos over UPnP AVTransport (after Metrolist's DlnaSession, GPL-3.0). The app keeps the
 * queue: a renderer plays one track, reports where it is when asked (every second while playing, every
 * five while paused), and the app sends the next one when it reports the end.
 */
class DlnaRenderer(
    private val receiver: LanReceiver,
    private val scope: CoroutineScope,
    private val publish: suspend (RemoteMedia) -> PublishedMedia?,
) : RemoteRenderer {
    override val id = receiver.id
    override val name = receiver.name
    override val kind = receiver.kind

    private val _status = MutableStateFlow(RemoteStatus())
    override val status: StateFlow<RemoteStatus> = _status

    private val avUrl: Url = checkNotNull(receiver.avTransportUrl)
    private val avType: String = checkNotNull(receiver.avTransportType)
    private val isSonos = receiver.kind == RemoteKind.SONOS

    private var pollJob: Job? = null
    private var seekRetryJob: Job? = null

    // Bumped by every load and seek, so a poll or a deferred seek that started before it is dropped.
    @Volatile private var generation = 0L

    // Many renderers (Samsung…) refuse Seek while STOPPED (UPnP 701): the target is kept and sent after Play.
    @Volatile private var pendingSeekMs: Long? = null

    @Volatile private var stopRequested = false

    @Volatile private var lastPlayingPositionMs: Long? = null

    @Volatile private var lastTrackUri: String? = null

    // One load at a time; a newer one waits for (or, cancelled by the player, replaces) the older.
    private val loadLock = Mutex()

    // Set while a track is being looked up and handed over: Play and Pause then only record the wish,
    // and the load starts playing (or not) by the latest one.
    @Volatile private var loading = false

    @Volatile private var intent = false

    // Never throws: a failure is reported as the status's error, and the session ends on it.
    override suspend fun load(
        media: RemoteMedia,
        positionMs: Long,
        autoplay: Boolean,
    ) = loadLock.withLock {
        loading = true
        intent = autoplay
        try {
            loadLocked(media, positionMs)
        } finally {
            loading = false
        }
    }

    private suspend fun loadLocked(
        media: RemoteMedia,
        positionMs: Long,
    ) {
        val published =
            try {
                publish(media)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Logger.w("LanCast", "no cast stream: ${e.message}")
                null
            } ?: run {
                _status.value = RemoteStatus(error = LanErrors.NO_STREAM)
                return
            }
        try {
            loadPublished(published, media, positionMs)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Logger.w("LanCast", "load failed: ${e.message}")
            _status.value = _status.value.copy(playing = false, buffering = false, error = _status.value.error ?: LanErrors.UNREACHABLE)
        }
    }

    private suspend fun loadPublished(
        published: PublishedMedia,
        media: RemoteMedia,
        positionMs: Long,
    ) {
        generation++
        seekRetryJob?.cancel()
        pendingSeekMs = null
        stopRequested = false
        lastPlayingPositionMs = null
        lastTrackUri = null
        runCatching { action("Stop") }
        // Some renderers refuse full DIDL-Lite: the fields every renderer takes, then no metadata at all.
        var failure: Exception? = null
        for (didl in listOf(didl(published, media, minimal = false), didl(published, media, minimal = true), "")) {
            failure =
                try {
                    action(
                        "SetAVTransportURI",
                        "<InstanceID>0</InstanceID><CurrentURI>${xmlEscape(published.url)}</CurrentURI>" +
                            "<CurrentURIMetaData>${xmlEscape(didl)}</CurrentURIMetaData>",
                    )
                    null
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Logger.w(TAG, "SetAVTransportURI refused: ${e.message}")
                    e
                }
            if (failure == null) break
        }
        failure?.let { throw it }
        normalizeSonosPlayMode()
        if (positionMs > 0 && runCatching { action("Seek", seekArgs(positionMs)) }.isFailure) pendingSeekMs = positionMs
        _status.value =
            RemoteStatus(playing = intent, buffering = intent, positionMs = positionMs, durationMs = published.durationMs.takeIf { it > 0 } ?: media.durationMs)
        var applied = intent
        if (applied) sendPlay()
        // A Play or Pause that came while those requests were in flight is applied before the load ends.
        while (intent != applied) {
            applied = intent
            if (applied) sendPlay() else pause(force = true)
        }
        ensurePolling()
    }

    override suspend fun play() {
        if (loading) {
            intent = true
            return
        }
        sendPlay()
    }

    private suspend fun sendPlay() {
        stopRequested = false
        action("Play", "<InstanceID>0</InstanceID><Speed>1</Speed>")
        _status.value = _status.value.copy(playing = true, finished = false)
        val target = pendingSeekMs?.takeIf { it > 0 } ?: return
        pendingSeekMs = null
        if (runCatching { action("Seek", seekArgs(target)) }.isSuccess) return
        // Still TRANSITIONING: wait (up to 5 s) for it to play, then seek once more.
        val expected = generation
        seekRetryJob?.cancel()
        seekRetryJob =
            scope.launch {
                for (attempt in 0 until 20) {
                    if (generation != expected || stopRequested) return@launch
                    val state = runCatching { xmlText(action("GetTransportInfo"), "CurrentTransportState") }.getOrNull()
                    if (state == "PLAYING" || state == "PAUSED_PLAYBACK") break
                    delay(250)
                }
                if (generation != expected || stopRequested) return@launch
                runCatching { action("Seek", seekArgs(target)) }
                    .onFailure { Logger.w(TAG, "renderer refused to resume at ${target / 1000}s: ${it.message}") }
            }
    }

    override suspend fun pause() = pause(force = false)

    private suspend fun pause(force: Boolean) {
        if (loading && !force) {
            intent = false
            return
        }
        action("Pause")
        _status.value = _status.value.copy(playing = false)
    }

    override suspend fun seek(positionMs: Long) {
        generation++
        seekRetryJob?.cancel()
        lastPlayingPositionMs = null
        lastTrackUri = null
        val state = _status.value
        if (!state.playing && state.positionMs == 0L && lastPollState == "STOPPED") {
            pendingSeekMs = positionMs
            _status.value = state.copy(positionMs = positionMs)
            return
        }
        runCatching { action("Seek", seekArgs(positionMs)) }
            .onSuccess { _status.value = _status.value.copy(positionMs = positionMs) }
            .onFailure { pendingSeekMs = positionMs }
    }

    override suspend fun stop() {
        stopRequested = true
        generation++
        seekRetryJob?.cancel()
        pollJob?.cancel()
        runCatching { action("Stop") }
        // The status is left as last reported: the player hands the track back from it.
    }

    @Volatile private var lastPollState: String? = null

    private fun ensurePolling() {
        if (pollJob?.isActive == true) return
        pollJob =
            scope.launch {
                var errors = 0
                while (isActive) {
                    delay(if (_status.value.playing) POLL_MS else IDLE_POLL_MS)
                    if (stopRequested) continue
                    if (runCatching { poll() }.isSuccess) {
                        errors = 0
                    } else if (++errors >= MAX_POLL_ERRORS) {
                        _status.value = _status.value.copy(playing = false, buffering = false, error = LanErrors.UNREACHABLE)
                        return@launch
                    }
                }
            }
    }

    private suspend fun poll() {
        val pollGeneration = generation
        val position = action("GetPositionInfo")
        val transport = action("GetTransportInfo")
        if (pollGeneration != generation || stopRequested) return
        val interval = POLL_MS
        val state = xmlText(transport, "CurrentTransportState")
        lastPollState = state
        val reported = parseUpnpTime(xmlText(position, "RelTime"))
        val current = _status.value
        val duration = parseUpnpTime(xmlText(position, "TrackDuration"))?.takeIf { it > 0 } ?: current.durationMs
        val trackUri = xmlText(position, "TrackURI")
        if (!trackUri.isNullOrEmpty() && lastTrackUri != null && trackUri != lastTrackUri) lastPlayingPositionMs = null
        val observed = reported ?: lastPlayingPositionMs ?: 0L
        val wasPlaying = current.playing && lastPlayingPositionMs != null
        val last = lastPlayingPositionMs ?: observed
        // Sonos with its own repeat still on jumps back to the start instead of stopping.
        val restarted =
            isSonos && wasPlaying && state == "PLAYING" && trackUri == lastTrackUri && duration > 0 &&
                last >= duration - 1_500 - interval && observed <= 3_000 && last - observed >= duration / 2
        val endedNearDuration = wasPlaying && state == "STOPPED" && duration > 0 && maxOf(observed, last) >= duration - 1_500 - interval
        val endedWithoutDuration = duration <= 0 && wasPlaying && state == "STOPPED" && last > 0
        if (restarted) {
            runCatching { action("Stop") }
            lastPlayingPositionMs = null
            lastTrackUri = null
        } else if (state == "PLAYING") {
            lastPlayingPositionMs = observed
            lastTrackUri = trackUri
        }
        val pending = pendingSeekMs
        if (state == "PLAYING" && pending != null && pending > 0) {
            pendingSeekMs = null
            runCatching { action("Seek", seekArgs(pending)) }
        }
        _status.value =
            RemoteStatus(
                playing = state == "PLAYING" || state == "TRANSITIONING",
                buffering = state == "TRANSITIONING",
                positionMs = if (state == "STOPPED" && pending != null) pending else reported ?: current.positionMs,
                durationMs = duration,
                finished = current.finished || restarted || endedNearDuration || endedWithoutDuration,
            )
    }

    private suspend fun normalizeSonosPlayMode() {
        if (!isSonos) return
        val mode = runCatching { xmlText(action("GetTransportSettings"), "PlayMode") }.getOrNull() ?: return
        if (mode != "NORMAL") runCatching { action("SetPlayMode", "<InstanceID>0</InstanceID><NewPlayMode>NORMAL</NewPlayMode>") }
    }

    private suspend fun action(
        name: String,
        arguments: String = "<InstanceID>0</InstanceID>",
    ): String = soap(avUrl, avType, name, arguments)

    private fun seekArgs(positionMs: Long) = "<InstanceID>0</InstanceID><Unit>REL_TIME</Unit><Target>${formatUpnpTime(positionMs)}</Target>"

    private fun didl(
        published: PublishedMedia,
        media: RemoteMedia,
        minimal: Boolean,
    ): String {
        val duration = published.durationMs.takeIf { it > 0 } ?: media.durationMs
        val res =
            """<res protocolInfo="http-get:*:${xmlEscape(published.mimeType)}:*"""" +
                (if (duration > 0) """ duration="${formatUpnpTime(duration)}.000"""" else "") +
                ">${xmlEscape(published.url)}</res>"
        val extra =
            if (minimal) {
                ""
            } else {
                "<upnp:artist>${xmlEscape(media.artist)}</upnp:artist><dc:creator>${xmlEscape(media.artist)}</dc:creator>" +
                    (media.artworkUrl?.let { "<upnp:albumArtURI>${xmlEscape(it)}</upnp:albumArtURI>" } ?: "")
            }
        return """<DIDL-Lite xmlns="urn:schemas-upnp-org:metadata-1-0/DIDL-Lite/" xmlns:dc="http://purl.org/dc/elements/1.1/" """ +
            """xmlns:upnp="urn:schemas-upnp-org:metadata-1-0/upnp/"><item id="0" parentID="-1" restricted="1">""" +
            "<dc:title>${xmlEscape(media.title)}</dc:title>$extra<upnp:class>object.item.audioItem.musicTrack</upnp:class>$res</item></DIDL-Lite>"
    }

    private companion object {
        const val TAG = "LanCast"
        const val POLL_MS = 1_000L
        const val IDLE_POLL_MS = 5_000L
        const val MAX_POLL_ERRORS = 5
    }
}
