@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package com.maxrave.kotlinytmusicscraper

import com.maxrave.kotlinytmusicscraper.cipher.FaradayCipherEngine
import com.maxrave.kotlinytmusicscraper.models.YouTubeClient.Companion.WEB_REMIX
import com.maxrave.kotlinytmusicscraper.models.response.PlayerResponse
import com.maxrave.ktorext.getEngine
import com.maxrave.logger.Logger
import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.http.URLBuilder
import io.ktor.http.parseQueryString
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Runnable
import platform.Foundation.NSLock
import platform.Foundation.NSThread
import platform.darwin.DISPATCH_TIME_FOREVER
import platform.darwin.dispatch_semaphore_create
import platform.darwin.dispatch_semaphore_signal
import platform.darwin.dispatch_semaphore_wait
import kotlin.coroutines.CoroutineContext
import kotlin.random.Random

private const val TAG = "PremiumAudio"
private val PREMIUM_ITAGS = setOf(141, 774)
private const val JS_THREAD_STACK_BYTES = 33_554_432uL // 32 MB; unsigned arithmetic is not constant-folded

/**
 * One thread with 32 MB of stack for QuickJS, as FaradayJsDecoder makes on the JVM: QuickJsEngine
 * lets scripts use 8 MB of native stack, YouTube's n-transform goes deep, and a secondary iOS thread
 * has only 512 KB — overrunning it is a SIGSEGV, not a JS error.
 */
private object QuickJsThread : CoroutineDispatcher() {
    private val lock = NSLock()
    private val tasks = ArrayDeque<Runnable>()
    private val signal = dispatch_semaphore_create(0)

    init {
        val thread =
            NSThread {
                while (true) {
                    dispatch_semaphore_wait(signal, DISPATCH_TIME_FOREVER)
                    lock.lock()
                    val task = tasks.removeFirstOrNull()
                    lock.unlock()
                    task?.run()
                }
            }
        thread.stackSize = JS_THREAD_STACK_BYTES
        thread.name = "QuickJs"
        thread.start()
    }

    override fun dispatch(
        context: CoroutineContext,
        block: Runnable,
    ) {
        lock.lock()
        tasks.addLast(block)
        lock.unlock()
        dispatch_semaphore_signal(signal)
    }
}

private val engine by lazy { FaradayCipherEngine(HttpClient(getEngine()), QuickJsThread) }

/**
 * What PipePipe's YoutubeStreamExtractor does for a signed-in account (fetchWebRemixJsonPlayer +
 * createDirectItag + deobfuscateDirectUrls): ask WEB_REMIX with the account's cookie and the player's
 * signature timestamp, solve the signature and `n` with the Faraday engine, append the request's cpn.
 * Only 141/774 are kept: Premium plays them with no GVS PO Token, while the 128 kbps renditions the
 * native client already returns need none either. Never throws; an empty list keeps the native formats.
 */
internal actual suspend fun premiumAudioFormats(
    ytMusic: Ytmusic,
    videoId: String,
): List<PlayerResponse.StreamingData.Format> {
    if (ytMusic.cookie.isNullOrEmpty()) return emptyList()
    return try {
        val info = engine.playerInfo() ?: return emptyList()
        val cpn = (1..16).map { CPN_ALPHABET[Random.nextInt(CPN_ALPHABET.length)] }.joinToString("")
        val response = ytMusic.player(WEB_REMIX, videoId, null, cpn, info.signatureTimestamp).body<PlayerResponse>()
        if (response.playabilityStatus.status != "OK") return emptyList()
        val premium = response.streamingData?.adaptiveFormats.orEmpty().filter { it.itag in PREMIUM_ITAGS }
        if (premium.isEmpty()) return emptyList()

        class Parts(
            val format: PlayerResponse.StreamingData.Format,
            val baseUrl: String,
            val signature: String?,
            val signatureParameter: String,
        )
        val parts =
            premium.mapNotNull { format ->
                val cipher = format.signatureCipher?.let { parseQueryString(it) }
                val baseUrl = format.url ?: cipher?.get("url") ?: return@mapNotNull null
                Parts(format, baseUrl, cipher?.get("s"), cipher?.get("sp") ?: "signature")
            }
        val nParameters = parts.mapNotNull { URLBuilder(it.baseUrl).parameters["n"] }
        val decoded = engine.decode(info.playerId, parts.mapNotNull { it.signature }, nParameters)
        parts.mapNotNull { part ->
            val url = URLBuilder(part.baseUrl)
            if (part.signature != null) {
                url.parameters[part.signatureParameter] = decoded.signatures[part.signature] ?: return@mapNotNull null
            }
            url.parameters["n"]?.let { n -> url.parameters["n"] = decoded.nParameters[n] ?: return@mapNotNull null }
            url.parameters["cpn"] = cpn
            part.format.copy(url = url.buildString(), signatureCipher = null)
        }.also { Logger.d(TAG, "$videoId: premium itags ${it.map { f -> f.itag }}") }
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (error: Exception) {
        Logger.w(TAG, "$videoId: no premium formats: ${error.message}")
        emptyList()
    }
}

private const val CPN_ALPHABET = "abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789-_"
