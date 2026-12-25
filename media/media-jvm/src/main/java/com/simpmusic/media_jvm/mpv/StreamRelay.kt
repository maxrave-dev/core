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

package com.simpmusic.media_jvm.mpv

import com.maxrave.ktorext.network.AppNetwork
import com.maxrave.ktorext.network.applyAppNetwork
import com.maxrave.ktorext.network.isHlsPlaylist
import com.maxrave.ktorext.network.isLocalHost
import com.maxrave.ktorext.network.rewriteHlsPlaylist
import com.maxrave.logger.Logger
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.content.OutgoingContent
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
import io.ktor.utils.io.writeFully
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import java.io.IOException
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.URI
import java.net.URLEncoder
import java.security.SecureRandom
import java.util.concurrent.TimeUnit

/**
 * Lets mpv's own downloads follow the app's proxy and Secure DNS.
 *
 * mpv (through FFmpeg) resolves names with the system DNS and uses no proxy for `https://` URLs
 * ("Proxies are not used for https URLs", mpv's options.rst), and every googlevideo stream is https.
 * While a proxy or Secure DNS is set, a stream URL is handed to mpv as a link to this relay instead:
 * a server on 127.0.0.1 only, behind a random path no other program can guess, that fetches the
 * real URL with the app's OkHttp (proxy, Secure DNS, "Downloaded music only") and passes the bytes
 * and the Range answer through unchanged, so seeking works as before.
 *
 * An HLS playlist (live streams, and the canvas when it is HLS) names every segment by its own URL,
 * so a relayed playlist comes back with each of those URLs turned into a relay link too.
 *
 * With none of proxy, Secure DNS or "Downloaded music only" set, [wrap] returns the URL untouched and
 * mpv connects directly, exactly as before.
 */
internal object StreamRelay {
    private const val TAG = "StreamRelay"

    private val token: String =
        ByteArray(16)
            .also { SecureRandom().nextBytes(it) }
            .joinToString("") { "%02x".format(it) }

    private val client: OkHttpClient by lazy {
        OkHttpClient
            .Builder()
            .applyAppNetwork()
            // Over HTTP/2 OkHttp takes up to 16 MB of a stream before mpv has asked for it, and mpv
            // stops asking once it is a few seconds ahead: the rest of every song that was playing
            // or ready to play lay in the Java heap. Over HTTP/1.1 it stays with the server.
            .protocols(listOf(Protocol.HTTP_1_1))
            .connectTimeout(30, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .build()
    }

    @Volatile
    private var server: EmbeddedServer<*, *>? = null

    @Volatile
    private var port: Int = 0

    /**
     * The URL mpv should open for [url]: the relay's link while it is needed, else [url] itself.
     * "Downloaded music only" counts as needed: the relay's client refuses the request, which is what
     * keeps a canvas from streaming then.
     */
    fun wrap(url: String): String {
        // Called from the player thread; a track loaded as the app starts waits for the saved settings.
        if (!AppNetwork.isLoaded) runBlocking { AppNetwork.awaitLoaded() }
        val settings = AppNetwork.current
        if (settings.proxy == null && settings.dohUrl == null && !settings.offlineOnly) return url
        if (!url.startsWith("https://") && !url.startsWith("http://")) return url
        val host = runCatching { URI(url).host }.getOrNull() ?: return url
        if (isLocalHost(host)) return url
        // Never the URL itself when the relay cannot start: that would go around the proxy, Secure
        // DNS or "Downloaded music only", which never fall back to a direct connection.
        val listening = ensureStarted() ?: return UNAVAILABLE
        return link(listening, url)
    }

    /** Refused at once (nothing listens on port 1), so the player reports an ordinary load error. */
    private const val UNAVAILABLE = "http://127.0.0.1:1/relay-unavailable"

    private fun link(
        listening: Int,
        url: String,
    ): String = "http://127.0.0.1:$listening/$token/s?u=" + URLEncoder.encode(url, Charsets.UTF_8)

    @Synchronized
    private fun ensureStarted(): Int? {
        if (server != null) return port
        return try {
            val free = ServerSocket().use {
                it.reuseAddress = true
                it.bind(InetSocketAddress("127.0.0.1", 0))
                it.localPort
            }
            val started =
                embeddedServer(CIO, port = free, host = "127.0.0.1") {
                    routing {
                        get("/{token}/s") { relay(call, head = false) }
                        head("/{token}/s") { relay(call, head = true) }
                    }
                }
            started.start(wait = false)
            server = started
            port = free
            Logger.i(TAG, "listening on 127.0.0.1:$free")
            free
        } catch (e: Exception) {
            Logger.e(TAG, "could not start: ${e.message}")
            null
        }
    }

    private suspend fun relay(
        call: ApplicationCall,
        head: Boolean,
    ) {
        if (call.parameters["token"] != token) return call.respond(HttpStatusCode.NotFound)
        val target =
            call.request.queryParameters["u"]?.takeIf { it.startsWith("https://") || it.startsWith("http://") }
                ?: return call.respond(HttpStatusCode.BadRequest)
        val request =
            Request
                .Builder()
                .url(target)
                .apply {
                    if (head) head() else get()
                    call.request.headers[HttpHeaders.Range]?.let { header("Range", it) }
                    call.request.headers[HttpHeaders.UserAgent]?.let { header("User-Agent", it) }
                    // The bytes go to mpv as they are; OkHttp must not unzip them on the way.
                    header("Accept-Encoding", "identity")
                }.build()
        val response =
            try {
                withContext(Dispatchers.IO) { client.newCall(request).execute() }
            } catch (e: IOException) {
                Logger.w(TAG, "upstream failed: ${e.message}")
                return call.respond(HttpStatusCode.BadGateway)
            }
        response.use { upstream ->
            PASSED_HEADERS.forEach { name -> upstream.header(name)?.let { call.response.header(name, it) } }
            val upstreamStatus = HttpStatusCode.fromValue(upstream.code)
            val upstreamType = upstream.header("Content-Type")?.let { runCatching { ContentType.parse(it) }.getOrNull() }
            val upstreamLength = upstream.header("Content-Length")?.toLongOrNull()
            if (!head && upstream.isSuccessful && isHlsPlaylist(target, upstream.header("Content-Type"))) {
                // Its segments must come through here too; see the class comment.
                val listening = port
                val body = withContext(Dispatchers.IO) { upstream.body.string() }
                val rewritten = rewriteHlsPlaylist(body, upstream.request.url.toString()) { link(listening, it) }
                call.respondText(rewritten, upstreamType ?: ContentType("application", "vnd.apple.mpegurl"), upstreamStatus)
                return
            }
            if (head) {
                call.respond(
                    object : OutgoingContent.NoContent() {
                        override val status = upstreamStatus
                        override val contentType = upstreamType
                        override val contentLength = upstreamLength
                    },
                )
                return
            }
            call.respond(
                object : OutgoingContent.WriteChannelContent() {
                    override val status = upstreamStatus
                    override val contentType = upstreamType
                    override val contentLength = upstreamLength

                    override suspend fun writeTo(channel: ByteWriteChannel) {
                        val input = upstream.body.byteStream()
                        val buffer = ByteArray(64 * 1024)
                        while (true) {
                            val read = withContext(Dispatchers.IO) { input.read(buffer) }
                            if (read < 0) break
                            channel.writeFully(buffer, 0, read)
                        }
                    }
                },
            )
        }
    }

    private val PASSED_HEADERS = listOf("Content-Range", "Accept-Ranges", "Last-Modified", "ETag")
}
