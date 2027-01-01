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

import com.maxrave.ktorext.getEngine
import com.maxrave.logger.Logger
import io.ktor.client.HttpClient
import io.ktor.client.request.header
import io.ktor.client.request.prepareGet
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsChannel
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.content.OutgoingContent
import io.ktor.http.contentLength
import io.ktor.http.isSuccess
import io.ktor.server.application.ApplicationCall
import io.ktor.server.cio.CIO
import io.ktor.server.engine.EmbeddedServer
import io.ktor.server.engine.embeddedServer
import io.ktor.server.response.header
import io.ktor.server.response.respond
import io.ktor.server.routing.get
import io.ktor.server.routing.head
import io.ktor.server.routing.routing
import io.ktor.utils.io.ByteWriteChannel
import io.ktor.utils.io.copyTo
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** One track the proxy serves: its current upstream link, and how to get a fresh one when it expires. */
class ProxiedTrack(
    @kotlin.concurrent.Volatile var url: String,
    val mimeType: String,
    val contentLength: Long?,
    /** A new link for the same file (same itag, same length), or null when there is none. */
    val refresh: suspend () -> String?,
)

/**
 * The audio a receiver fetches, one server per cast session. Each track gets its own random path
 * (a new one per track, so a late request for the old track never gets the new one's bytes); no link
 * ever comes from a request; only the receiver (or the speakers of its Sonos group) may connect.
 * Range requests pass through to YouTube with the app's own client, so the proxy, Secure DNS and
 * "Downloaded music only" apply, and an expired link (401/403/410) is refreshed once.
 *
 * Kept apart from the loopback relays (StreamRelay, IosStreamRelay): those take the target link
 * from the request and must never listen on the network.
 */
class CastProxy(
    private val peers: Set<String>,
    receiverHost: String,
) {
    private val client by lazy { HttpClient(getEngine()) { expectSuccess = false } }
    private val tracks = mutableMapOf<String, ProxiedTrack>()
    private val lock = Mutex()
    private var server: EmbeddedServer<*, *>? = null
    private var port = 0

    // The address the receiver reaches this device on: the interface in its /24, else the first one.
    private val ownHost: String? =
        ownLanAddresses().let { own -> own.firstOrNull { subnet24(it) == subnet24(receiverHost) } ?: own.firstOrNull() }

    suspend fun start() {
        if (server != null) return
        val host = checkNotNull(ownHost) { "Not on a local network" }
        val started =
            embeddedServer(CIO, port = 0, host = "0.0.0.0") {
                routing {
                    get("/{token}") { serve(call, head = false) }
                    head("/{token}") { serve(call, head = true) }
                }
            }
        withContext(Dispatchers.Default) { started.startSuspend(wait = false) }
        port = started.engine.resolvedConnectors().first().port
        server = started
        Logger.i(TAG, "cast proxy on $host:$port")
    }

    /** The link the receiver should fetch [track] from. */
    suspend fun publish(track: ProxiedTrack): String {
        val token = secureRandomBytes(24).joinToString("") { (it.toInt() and 0xff).toString(16).padStart(2, '0') }
        lock.withLock {
            // The last few stay served: a slower, superseded load must not take the newer link away.
            tracks["$token.m4a"] = track
            while (tracks.size > KEPT_TRACKS) tracks.remove(tracks.keys.first())
        }
        return "http://$ownHost:$port/$token.m4a"
    }

    @kotlin.concurrent.Volatile private var refused = false

    /**
     * Stops serving at once, without suspending: for iOS's background deadline, when the app may be
     * suspended the moment the caller returns. [close] still runs later to release the rest.
     */
    fun closeNow() {
        refused = true
        runCatching { server?.stop(gracePeriodMillis = 0, timeoutMillis = 100) }
    }

    suspend fun close() {
        lock.withLock { tracks.clear() }
        runCatching { server?.stopSuspend(gracePeriodMillis = 0, timeoutMillis = 500) }
        server = null
    }

    private suspend fun serve(
        call: ApplicationCall,
        head: Boolean,
    ) {
        if (refused || call.request.local.remoteAddress !in peers) return call.respond(HttpStatusCode.Forbidden)
        val track = lock.withLock { tracks[call.parameters["token"]] } ?: return call.respond(HttpStatusCode.NotFound)
        val range = call.request.headers[HttpHeaders.Range]
        if (head) {
            call.response.header(HttpHeaders.AcceptRanges, "bytes")
            return call.respond(
                object : OutgoingContent.NoContent() {
                    override val status = HttpStatusCode.OK
                    override val contentType = ContentType.parse(track.mimeType)
                    override val contentLength = track.contentLength
                },
            )
        }
        try {
            var attempt = 0
            while (true) {
                val upstreamUrl = track.url
                val done =
                    client
                        .prepareGet(upstreamUrl) {
                            range?.let { header(HttpHeaders.Range, it) }
                            header(HttpHeaders.AcceptEncoding, "identity")
                        }.execute { upstream ->
                            if (upstream.status.value in EXPIRED && attempt == 0) return@execute false
                            respondFrom(call, upstream, track)
                            true
                        }
                if (done) return
                attempt++
                // The receiver has read part of this file already: only the same file will do.
                track.url = track.refresh() ?: return call.respond(HttpStatusCode.BadGateway)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Logger.w(TAG, "upstream failed: ${e.message}")
            if (!call.response.isCommitted) call.respond(HttpStatusCode.BadGateway)
        }
    }

    private suspend fun respondFrom(
        call: ApplicationCall,
        upstream: HttpResponse,
        track: ProxiedTrack,
    ) {
        PASSED_HEADERS.forEach { name -> upstream.headers[name]?.let { call.response.header(name, it) } }
        if (!upstream.status.isSuccess()) return call.respond(upstream.status)
        val body = upstream.bodyAsChannel()
        val length = upstream.contentLength()
        call.respond(
            object : OutgoingContent.WriteChannelContent() {
                override val status = upstream.status
                override val contentType = ContentType.parse(track.mimeType)
                override val contentLength = length

                override suspend fun writeTo(channel: ByteWriteChannel) {
                    body.copyTo(channel)
                }
            },
        )
    }

    private companion object {
        const val TAG = "LanCast"
        val EXPIRED = setOf(401, 403, 410)
        const val KEPT_TRACKS = 3
        val PASSED_HEADERS = listOf("Content-Range", "Accept-Ranges", "Last-Modified", "ETag")
    }
}
