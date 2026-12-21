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

package com.maxrave.data.player

import com.maxrave.ktorext.getEngine
import com.maxrave.ktorext.network.AppNetwork
import com.maxrave.ktorext.network.isHlsPlaylist
import com.maxrave.ktorext.network.isLocalHost
import com.maxrave.ktorext.network.rewriteHlsPlaylist
import com.maxrave.logger.Logger
import io.ktor.client.HttpClient
import io.ktor.client.request.header
import io.ktor.client.request.prepareRequest
import io.ktor.client.statement.bodyAsChannel
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.http.Url
import io.ktor.http.content.OutgoingContent
import io.ktor.http.contentLength
import io.ktor.http.contentType
import io.ktor.http.encodeURLParameter
import io.ktor.http.isSuccess
import io.ktor.network.selector.SelectorManager
import io.ktor.network.sockets.aSocket
import io.ktor.server.application.ApplicationCall
import io.ktor.server.cio.CIO
import io.ktor.server.engine.EmbeddedServer
import io.ktor.server.engine.embeddedServer
import io.ktor.server.response.header
import io.ktor.server.response.respond
import io.ktor.server.response.respondText
import io.ktor.server.routing.get
import io.ktor.server.routing.head
import io.ktor.server.routing.routing
import io.ktor.utils.io.ByteWriteChannel
import io.ktor.utils.io.copyTo
import kotlinx.coroutines.CancellationException
import kotlin.concurrent.Volatile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import platform.Foundation.NSUUID
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeSource

/**
 * Lets AVPlayer's own downloads follow the app's proxy, Secure DNS and "Downloaded music only".
 *
 * AVPlayer opens video, HLS and its fallback items itself, and `AVURLAsset` takes no proxy or URL
 * session from the app. Its resource-loader delegate cannot help either: for HLS it may supply the
 * playlists but must fetch the media segments itself (Apple's media engineers: "AVFoundation requires
 * the ability to load HLS media segments directly in order to drive its bit rate adaptation"). So
 * while any of those settings is on, a stream URL is handed to AVPlayer as a link to this relay
 * instead: a server on 127.0.0.1 only, behind a random path no other app can guess, that fetches the
 * real URL with the app's Ktor client (Darwin, so the proxy and Secure DNS apply, and the
 * "Downloaded music only" check) and passes the bytes and the Range answer through. An HLS playlist
 * comes back with each URL in it turned into a relay link, so the segments come through here too.
 *
 * With none of those settings on, [wrap] returns the URL untouched and AVPlayer connects directly,
 * exactly as before. The server starts on the first URL that needs it and is checked again before
 * use, because iOS may take a suspended app's listening socket back.
 */
object IosStreamRelay {
    private const val TAG = "StreamRelay"
    private const val PATH = "s"

    private val token: String = NSUUID().UUIDString.replace("-", "").lowercase()
    private val client by lazy { HttpClient(getEngine()) { expectSuccess = false } }
    private val selector by lazy { SelectorManager(Dispatchers.Default) }

    private val lock = Mutex()
    private var server: EmbeddedServer<*, *>? = null
    private var port = 0
    private var checkedAt = TimeSource.Monotonic.markNow()

    // Set when the app leaves the screen: a suspended app's listening socket can be taken back, so the
    // next use checks it for real however recent the last check was.
    @Volatile private var recheck = false

    /** From the app's background hook: the next link handed out checks the socket first. */
    fun checkOnNextUse() {
        recheck = true
    }

    /** The URL AVPlayer should open for [url]: the relay's link while it is needed, else [url] itself. */
    suspend fun wrap(url: String): String {
        AppNetwork.awaitLoaded()
        val settings = AppNetwork.current
        if (settings.proxy == null && settings.dohUrl == null && !settings.offlineOnly) return url
        if (!url.startsWith("https://") && !url.startsWith("http://")) return url
        val host = runCatching { Url(url).host }.getOrNull() ?: return url
        if (isLocalHost(host)) return url
        // Never the URL itself when the relay cannot start: that would go around the proxy, Secure
        // DNS or "Downloaded music only", which never fall back to a direct connection.
        val listening = ensureRunning() ?: return UNAVAILABLE
        return link(listening, url)
    }

    /** Refused at once (nothing listens on port 1), so the player reports an ordinary load error. */
    private const val UNAVAILABLE = "http://127.0.0.1:1/relay-unavailable"

    private fun link(
        listening: Int,
        url: String,
    ): String = "http://127.0.0.1:$listening/$token/$PATH?u=" + url.encodeURLParameter()

    private suspend fun ensureRunning(): Int? =
        lock.withLock {
            val running = server
            if (running != null) {
                // Checked at most every 10 s, counted from the last real check.
                if (!recheck && checkedAt.elapsedNow() < 10.seconds) return@withLock port
                recheck = false
                if (accepts(port)) {
                    checkedAt = TimeSource.Monotonic.markNow()
                    return@withLock port
                }
                Logger.w(TAG, "listening socket is gone, starting again")
                runCatching { running.stopSuspend(gracePeriodMillis = 0, timeoutMillis = 500) }
                server = null
            }
            // The same port first, so links already handed to a player still reach the relay.
            start(port) ?: start(0)
        }

    private suspend fun accepts(listening: Int): Boolean =
        withTimeoutOrNull(1.seconds) {
            runCatching { aSocket(selector).tcp().connect("127.0.0.1", listening).close() }.isSuccess
        } == true

    private suspend fun start(wanted: Int): Int? =
        try {
            val started =
                embeddedServer(CIO, port = wanted, host = "127.0.0.1") {
                    routing {
                        get("/{token}/$PATH") { relay(call, head = false) }
                        head("/{token}/$PATH") { relay(call, head = true) }
                    }
                }
            withContext(Dispatchers.Default) { started.startSuspend(wait = false) }
            val listening = started.engine.resolvedConnectors().first().port
            server = started
            port = listening
            checkedAt = TimeSource.Monotonic.markNow()
            Logger.i(TAG, "listening on 127.0.0.1:$listening")
            listening
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (wanted == 0) Logger.e(TAG, "could not start: ${e.message}")
            null
        }

    private suspend fun relay(
        call: ApplicationCall,
        head: Boolean,
    ) {
        if (call.parameters["token"] != token) return call.respond(HttpStatusCode.NotFound)
        val target =
            call.request.queryParameters["u"]?.takeIf { it.startsWith("https://") || it.startsWith("http://") }
                ?: return call.respond(HttpStatusCode.BadRequest)
        try {
            client
                .prepareRequest(target) {
                    method = if (head) HttpMethod.Head else HttpMethod.Get
                    call.request.headers[HttpHeaders.Range]?.let { header(HttpHeaders.Range, it) }
                    call.request.headers[HttpHeaders.UserAgent]?.let { header(HttpHeaders.UserAgent, it) }
                    // The bytes go to AVPlayer as they are.
                    header(HttpHeaders.AcceptEncoding, "identity")
                }.execute { upstream ->
                    PASSED_HEADERS.forEach { name -> upstream.headers[name]?.let { call.response.header(name, it) } }
                    val upstreamStatus = upstream.status
                    val upstreamType = upstream.contentType()
                    val upstreamLength = upstream.contentLength()
                    if (!head && upstreamStatus.isSuccess() && isHlsPlaylist(target, upstream.headers[HttpHeaders.ContentType])) {
                        val listening = port
                        val rewritten = rewriteHlsPlaylist(upstream.bodyAsText(), upstream.call.request.url.toString()) { link(listening, it) }
                        call.respondText(rewritten, upstreamType ?: ContentType("application", "vnd.apple.mpegurl"), upstreamStatus)
                        return@execute
                    }
                    if (head) {
                        call.respond(
                            object : OutgoingContent.NoContent() {
                                override val status = upstreamStatus
                                override val contentType = upstreamType
                                override val contentLength = upstreamLength
                            },
                        )
                        return@execute
                    }
                    val body = upstream.bodyAsChannel()
                    call.respond(
                        object : OutgoingContent.WriteChannelContent() {
                            override val status = upstreamStatus
                            override val contentType = upstreamType
                            override val contentLength = upstreamLength

                            override suspend fun writeTo(channel: ByteWriteChannel) {
                                body.copyTo(channel)
                            }
                        },
                    )
                }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // Also how "Downloaded music only" refuses: the client fails before connecting.
            Logger.w(TAG, "upstream failed: ${e.message}")
            if (!call.response.isCommitted) call.respond(HttpStatusCode.BadGateway)
        }
    }

    private val PASSED_HEADERS = listOf("Content-Range", "Accept-Ranges", "Last-Modified", "ETag")
}
