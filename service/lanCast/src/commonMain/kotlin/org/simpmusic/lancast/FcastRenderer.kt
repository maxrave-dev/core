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

import com.maxrave.domain.mediaservice.player.RemoteMedia
import com.maxrave.domain.mediaservice.player.RemoteRenderer
import com.maxrave.domain.mediaservice.player.RemoteStatus
import com.maxrave.logger.Logger
import io.ktor.network.selector.SelectorManager
import io.ktor.network.sockets.Socket
import io.ktor.network.sockets.aSocket
import io.ktor.network.sockets.openReadChannel
import io.ktor.network.sockets.openWriteChannel
import io.ktor.utils.io.ByteReadChannel
import io.ktor.utils.io.ByteWriteChannel
import io.ktor.utils.io.readFully
import io.ktor.utils.io.writeFully
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.put
import kotlin.concurrent.Volatile

/**
 * FCast v3 over plain TCP (after Metrolist's FcastSession, GPL-3.0): `[size LE][opcode][JSON]`
 * packets on port 46899. v3 has no "load paused" command, so a track handed over while paused is
 * only remembered here and sent with the first Play.
 */
class FcastRenderer(
    private val receiver: LanReceiver,
    private val scope: CoroutineScope,
    private val publish: suspend (RemoteMedia) -> PublishedMedia?,
) : RemoteRenderer {
    override val id = receiver.id
    override val name = receiver.name
    override val kind = receiver.kind

    private val _status = MutableStateFlow(RemoteStatus())
    override val status: StateFlow<RemoteStatus> = _status

    private val json = Json { ignoreUnknownKeys = true }
    private val writeLock = Mutex()
    private var selector: SelectorManager? = null
    private var socket: Socket? = null
    private var output: ByteWriteChannel? = null
    private var readerJob: Job? = null
    private var heartbeatJob: Job? = null

    // The track loaded while paused, sent with the first Play.
    private var held: Pair<PublishedMedia, RemoteMedia>? = null
    private var heldPositionMs = 0L

    @Volatile private var currentUrl: String? = null

    @Volatile private var closed = false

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
        ensureConnected()
        currentUrl = published.url
        _status.value = RemoteStatus(playing = intent, buffering = intent, positionMs = positionMs, durationMs = published.durationMs)
        var applied = intent
        if (applied) {
            held = null
            sendPlay(published, media, positionMs)
        } else {
            // The receiver may still be playing the track sent before this one: v3 cannot load paused,
            // so that one is stopped and this one waits here for Play.
            if (sentAny) send(OP_STOP)
            held = published to media
            heldPositionMs = positionMs
        }
        // A Play or Pause that came while those packets went out is applied before the load ends.
        while (intent != applied) {
            applied = intent
            if (applied) {
                resumeOrSendHeld()
            } else {
                if (held == null) send(OP_PAUSE)
                _status.value = _status.value.copy(playing = false)
            }
        }
    }

    override suspend fun play() {
        if (loading) {
            intent = true
            return
        }
        resumeOrSendHeld()
    }

    private suspend fun resumeOrSendHeld() {
        val waiting = held
        if (waiting != null) {
            held = null
            sendPlay(waiting.first, waiting.second, heldPositionMs)
        } else {
            send(OP_RESUME)
        }
        _status.value = _status.value.copy(playing = true, finished = false)
    }

    override suspend fun pause() {
        if (loading) {
            intent = false
            return
        }
        if (held == null) send(OP_PAUSE)
        _status.value = _status.value.copy(playing = false)
    }

    override suspend fun seek(positionMs: Long) {
        if (held != null) {
            heldPositionMs = positionMs
        } else {
            send(OP_SEEK, buildJsonObject { put("time", positionMs / 1000.0) }.toString())
        }
        _status.value = _status.value.copy(positionMs = positionMs)
    }

    override suspend fun stop() {
        runCatching { send(OP_STOP) }
        close()
    }

    private suspend fun ensureConnected() {
        check(!closed) { "FCast session closed" }
        if (socket != null) return
        val manager = SelectorManager(Dispatchers.Default)
        val connected =
            withTimeoutOrNull(CONNECT_TIMEOUT_MS) { aSocket(manager).tcp().connect(receiver.host, receiver.port) }
                ?: run {
                    manager.close()
                    error("FCast receiver did not answer")
                }
        selector = manager
        socket = connected
        output = connected.openWriteChannel(autoFlush = true)
        val version = CompletableDeferred<Int>()
        val input = connected.openReadChannel()
        readerJob = scope.launch { readLoop(input, version) }
        send(OP_VERSION, buildJsonObject { put("version", PROTOCOL_VERSION) }.toString())
        // A v4 receiver that will not speak v3 closes the connection instead of answering.
        val theirs = withTimeoutOrNull(CONNECT_TIMEOUT_MS) { version.await() } ?: 1
        if (closed) error(LanErrors.INCOMPATIBLE)
        if (minOf(PROTOCOL_VERSION, theirs) >= 3) {
            send(
                OP_INITIAL,
                buildJsonObject {
                    put("displayName", "SimpMusic")
                    put("appName", "SimpMusic")
                }.toString(),
            )
            send(OP_SUBSCRIBE_EVENT, buildJsonObject { put("event", buildJsonObject { put("type", EVENT_MEDIA_ITEM_END) }) }.toString())
        }
        heartbeatJob =
            scope.launch {
                while (isActive && !closed) {
                    delay(HEARTBEAT_MS)
                    runCatching { send(OP_PING) }.onFailure { fail(LanErrors.UNREACHABLE) }
                }
            }
    }

    // Whether a track was ever sent in this session, so there may be one playing on the receiver.
    private var sentAny = false

    private suspend fun sendPlay(
        published: PublishedMedia,
        media: RemoteMedia,
        positionMs: Long,
    ) {
        sentAny = true
        sendPlayPacket(published, media, positionMs)
    }

    private suspend fun sendPlayPacket(
        published: PublishedMedia,
        media: RemoteMedia,
        positionMs: Long,
    ) = send(
        OP_PLAY,
        buildJsonObject {
            put("container", published.mimeType)
            put("url", published.url)
            put("time", positionMs / 1000.0)
            put("speed", 1.0)
            put(
                "metadata",
                buildJsonObject {
                    put("type", 0)
                    put("title", media.title)
                    media.artworkUrl?.let { put("thumbnailUrl", it) }
                },
            )
        }.toString(),
    )

    private suspend fun readLoop(
        input: ByteReadChannel,
        version: CompletableDeferred<Int>,
    ) {
        try {
            val header = ByteArray(4)
            while (!closed) {
                input.readFully(header)
                val size =
                    (header[0].toInt() and 0xff) or ((header[1].toInt() and 0xff) shl 8) or
                        ((header[2].toInt() and 0xff) shl 16) or ((header[3].toInt() and 0xff) shl 24)
                require(size in 1..MAX_PACKET)
                val packet = ByteArray(size)
                input.readFully(packet)
                handle(packet[0].toInt() and 0xff, if (size > 1) packet.copyOfRange(1, size).decodeToString() else null, version)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (!closed) fail(if (!version.isCompleted) LanErrors.INCOMPATIBLE else LanErrors.UNREACHABLE)
        }
    }

    private suspend fun handle(
        opcode: Int,
        body: String?,
        version: CompletableDeferred<Int>,
    ) {
        val payload = body?.let { runCatching { json.parseToJsonElement(it) as? JsonObject }.getOrNull() }
        when (opcode) {
            OP_VERSION -> (payload?.get("version") as? JsonPrimitive)?.intOrNull?.let { if (!version.isCompleted) version.complete(it) }
            OP_PLAYBACK_UPDATE -> {
                if (held != null || payload == null) return
                val state = (payload["state"] as? JsonPrimitive)?.intOrNull
                val time = (payload["time"] as? JsonPrimitive)?.doubleOrNull?.times(1000)?.toLong()
                val duration = (payload["duration"] as? JsonPrimitive)?.doubleOrNull?.times(1000)?.toLong()
                val current = _status.value
                val position = time ?: current.positionMs
                val length = duration?.takeIf { it > 0 } ?: current.durationMs
                val ended = current.playing && state == STATE_IDLE && length > 0 && position >= length - 1_500
                _status.value =
                    current.copy(
                        playing = state == STATE_PLAYING,
                        buffering = false,
                        positionMs = position,
                        durationMs = length,
                        finished = current.finished || ended,
                    )
            }
            OP_EVENT -> {
                val event = payload?.get("event") as? JsonObject ?: return
                val type = (event["type"] as? JsonPrimitive)?.intOrNull
                val url = ((event["item"] as? JsonObject)?.get("url") as? JsonPrimitive)?.contentOrNull
                if (type == EVENT_MEDIA_ITEM_END && url == currentUrl) {
                    _status.value = _status.value.copy(playing = false, finished = true)
                }
            }
            OP_PLAYBACK_ERROR -> fail(LanErrors.UNREACHABLE)
            OP_PING -> send(OP_PONG)
        }
    }

    private suspend fun send(
        opcode: Int,
        body: String? = null,
    ) {
        if (closed) return
        val bytes = body?.encodeToByteArray() ?: ByteArray(0)
        val size = bytes.size + 1
        require(size <= MAX_PACKET)
        val packet = byteArrayOf(size.toByte(), (size shr 8).toByte(), (size shr 16).toByte(), (size shr 24).toByte(), opcode.toByte()) + bytes
        writeLock.withLock { checkNotNull(output).writeFully(packet) }
    }

    private fun fail(reason: String) {
        Logger.w("LanCast", "FCast: $reason")
        // The first reason sticks: a refused version closes the socket, which then reads as a lost connection.
        _status.value = _status.value.copy(playing = false, buffering = false, error = _status.value.error ?: reason)
        close()
    }

    private fun close() {
        if (closed) return
        closed = true
        heartbeatJob?.cancel()
        readerJob?.cancel()
        runCatching { socket?.close() }
        runCatching { selector?.close() }
    }

    private companion object {
        const val PROTOCOL_VERSION = 3
        const val MAX_PACKET = 32_000
        const val CONNECT_TIMEOUT_MS = 8_000L
        const val HEARTBEAT_MS = 10_000L
        const val EVENT_MEDIA_ITEM_END = 1
        const val STATE_IDLE = 0
        const val STATE_PLAYING = 1
        const val OP_PLAY = 1
        const val OP_PAUSE = 2
        const val OP_RESUME = 3
        const val OP_STOP = 4
        const val OP_SEEK = 5
        const val OP_PLAYBACK_UPDATE = 6
        const val OP_PLAYBACK_ERROR = 9
        const val OP_VERSION = 11
        const val OP_PING = 12
        const val OP_PONG = 13
        const val OP_INITIAL = 14
        const val OP_SUBSCRIBE_EVENT = 17
        const val OP_EVENT = 19
    }
}
