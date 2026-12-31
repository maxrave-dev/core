package org.simpmusic.loginsync.connect

import com.maxrave.ktorext.getEngine
import com.maxrave.logger.Logger
import io.ktor.client.HttpClient
import io.ktor.client.plugins.UserAgent
import io.ktor.client.plugins.websocket.DefaultClientWebSocketSession
import io.ktor.client.plugins.websocket.WebSockets
import io.ktor.client.plugins.websocket.webSocketSession
import io.ktor.websocket.Frame
import io.ktor.websocket.close
import io.ktor.websocket.readText
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlin.coroutines.CoroutineContext
import kotlin.io.encoding.Base64

private const val TAG = "ConnectRelay"

/**
 * The socket half of SimpMusic Connect: one WebSocket to the relay (`server/connect-relay` in the app
 * repository), reconnected for as long as Connect is on.
 *
 * Carries opaque bytes, like the rest of this module. Sealing happens here so nothing above ever
 * handles ciphertext, but what a payload means — states, commands, handoffs — is the data layer's
 * business.
 */
class ConnectRelayClient(
    userAgent: String,
    dispatcher: CoroutineContext = Dispatchers.Default,
) : CoroutineScope {
    override val coroutineContext: CoroutineContext = SupervisorJob() + dispatcher

    sealed interface Event {
        /** In the group. [peers] are the other devices online right now. */
        data class Connected(
            val selfId: String,
            val peers: List<String>,
        ) : Event

        data class PeerJoined(
            val id: String,
        ) : Event

        data class PeerLeft(
            val id: String,
        ) : Event

        /** A payload another device sealed with the group key, already opened. */
        data class Message(
            val from: String,
            val payload: ByteArray,
        ) : Event

        data class Disconnected(
            val reason: String?,
        ) : Event
    }

    private val client =
        HttpClient(getEngine()) {
            install(UserAgent) { agent = userAgent }
            install(WebSockets)
        }

    private val json = Json { ignoreUnknownKeys = true }

    private val _events = MutableSharedFlow<Event>(extraBufferCapacity = 256)
    val events: SharedFlow<Event> = _events.asSharedFlow()

    private val _connected = MutableStateFlow(false)
    val connected: StateFlow<Boolean> = _connected.asStateFlow()

    private var loop: Job? = null
    private var session: DefaultClientWebSocketSession? = null
    private var key: ByteArray? = null

    /** Connects (or reconnects with new settings). Retries forever with backoff until [stop]. */
    fun start(
        serverUrl: String,
        key: ByteArray,
        deviceId: String,
    ) {
        stop()
        this.key = key
        val url = socketUrl(serverUrl, ConnectCrypto.groupId(key), deviceId)
        loop =
            launch {
                var backoff = INITIAL_BACKOFF_MS
                while (isActive) {
                    val startedAt = nowMs()
                    try {
                        runSession(url)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        Logger.w(TAG, "Relay connection failed: ${e::class.simpleName}: ${e.message}")
                        _events.emit(Event.Disconnected(e.message))
                    }
                    _connected.value = false
                    session = null
                    // A session that lived a while was a real connection, not a failing one: start over.
                    if (nowMs() - startedAt > STABLE_SESSION_MS) backoff = INITIAL_BACKOFF_MS
                    delay(backoff)
                    backoff = (backoff * 2).coerceAtMost(MAX_BACKOFF_MS)
                }
            }
    }

    fun stop() {
        loop?.cancel()
        loop = null
        val s = session
        session = null
        _connected.value = false
        if (s != null) launch { runCatching { s.close() } }
    }

    /** Sends to one device, or to every other device when [to] is null. False when offline. */
    fun send(
        payload: ByteArray,
        to: String? = null,
    ): Boolean {
        val s = session ?: return false
        val k = key ?: return false
        val body = Base64.encode(ConnectCrypto.seal(k, payload))
        val text = json.encodeToString(OutFrame.serializer(), OutFrame(t = "msg", to = to, d = body))
        if (text.length > MAX_FRAME_CHARS) {
            Logger.w(TAG, "Dropped a ${text.length}-char frame: over the relay's limit")
            return false
        }
        return s.outgoing.trySend(Frame.Text(text)).isSuccess
    }

    private suspend fun runSession(url: String) {
        val s = client.webSocketSession(url)
        session = s
        Logger.i(TAG, "Relay socket open")
        val pinger =
            launch {
                while (isActive) {
                    delay(PING_INTERVAL_MS)
                    s.outgoing.trySend(Frame.Text("ping"))
                }
            }
        try {
            for (frame in s.incoming) {
                if (frame !is Frame.Text) continue
                val text = frame.readText()
                if (text == "pong") continue
                handle(text)
            }
            Logger.i(TAG, "Relay socket closed by the server")
            _events.emit(Event.Disconnected("closed"))
        } finally {
            pinger.cancel()
        }
    }

    private suspend fun handle(text: String) {
        val frame = runCatching { json.decodeFromString(InFrame.serializer(), text) }.getOrNull() ?: return
        when (frame.t) {
            "hello" -> {
                _connected.value = true
                _events.emit(Event.Connected(frame.you.orEmpty(), frame.peers.orEmpty()))
            }
            "join" -> frame.id?.let { _events.emit(Event.PeerJoined(it)) }
            "leave" -> frame.id?.let { _events.emit(Event.PeerLeft(it)) }
            "msg" -> {
                val from = frame.from ?: return
                val sealed = runCatching { Base64.decode(frame.d.orEmpty()) }.getOrNull() ?: return
                val plain = key?.let { ConnectCrypto.open(it, sealed) }
                if (plain == null) {
                    // Someone in the group with the wrong key: a different code, or a forgery.
                    Logger.w(TAG, "Dropped a message from $from that does not open with our key")
                    return
                }
                _events.emit(Event.Message(from, plain))
            }
            "err" -> Logger.w(TAG, "Relay says: ${frame.m}")
        }
    }

    @Serializable
    private data class OutFrame(
        val t: String,
        val to: String? = null,
        val d: String,
    )

    @Serializable
    private data class InFrame(
        val t: String,
        val you: String? = null,
        val peers: List<String>? = null,
        val id: String? = null,
        val from: String? = null,
        val d: String? = null,
        val m: String? = null,
        @SerialName("v") val version: Int? = null,
    )

    companion object {
        private const val INITIAL_BACKOFF_MS = 1_000L
        private const val MAX_BACKOFF_MS = 30_000L
        private const val STABLE_SESSION_MS = 60_000L
        private const val PING_INTERVAL_MS = 25_000L

        /** The relay refuses frames over 64 KB; stay under it with room for the envelope. */
        private const val MAX_FRAME_CHARS = 60 * 1024

        /** `https://x.workers.dev` and `wss://x.workers.dev/` both work: users paste either. */
        fun socketUrl(
            serverUrl: String,
            groupId: String,
            deviceId: String,
        ): String {
            val base =
                serverUrl
                    .trim()
                    .trimEnd('/')
                    .let {
                        when {
                            it.startsWith("https://") -> "wss://" + it.removePrefix("https://")
                            it.startsWith("http://") -> "ws://" + it.removePrefix("http://")
                            it.startsWith("wss://") || it.startsWith("ws://") -> it
                            else -> "wss://$it"
                        }
                    }
            return "$base/v1/groups/$groupId/ws?device=$deviceId"
        }

        private val clockStart = kotlin.time.TimeSource.Monotonic.markNow()

        private fun nowMs(): Long = clockStart.elapsedNow().inWholeMilliseconds
    }
}
