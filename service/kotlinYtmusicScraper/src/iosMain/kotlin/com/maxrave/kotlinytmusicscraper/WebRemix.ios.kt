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

private const val TAG = "WebRemix"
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

internal actual suspend fun invalidateLocalCipher() = engine.invalidate()

/**
 * PipePipe's WEB_REMIX supplement for a signed-in account (`fetchWebRemixJsonPlayer` +
 * `extractDirectFormats` + `createDirectItag` + `deobfuscateDirectUrls`, PipePipeExtractor 78e6f0d162):
 * ask WEB_REMIX with the account's cookie and the player's signature timestamp, take every adaptive
 * format, solve the signature and `n`, append this request's own cpn.
 *
 * The player metadata comes from the device first and from api.pipepipe.dev when it has none
 * (`getPlayerMetadata`); with [NativeCipher.API] there is no local decoder, so it comes from the API
 * alone. Challenges go the same way: the device first, the API for anything it could not solve
 * (`decodeBatch`), or the API alone.
 */
internal actual suspend fun webRemixFormats(
    ytMusic: Ytmusic,
    videoId: String,
    cipher: NativeCipher,
): WebRemixFormats? {
    val none = WebRemixFormats(emptyList(), null)
    // Only when logged in, as PipePipe asks only when it holds tokens.
    if (ytMusic.cookie.isNullOrEmpty()) return none
    val response =
        try {
            val local = if (cipher == NativeCipher.LOCAL) engine.playerInfo() else null
            val metadata =
                local?.let { it.playerId to it.signatureTimestamp } ?: ytMusic.pipePipeLatestPlayer()
                    ?: return none.also { Logger.w(TAG, "$videoId: no player metadata, no WEB_REMIX") }
            val cpn = (1..16).map { CPN_ALPHABET[Random.nextInt(CPN_ALPHABET.length)] }.joinToString("")
            val body = ytMusic.player(WEB_REMIX, videoId, null, cpn, metadata.second).body<PlayerResponse>()
            Triple(body, metadata.first, cpn)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            // A supplementary source: its failures never fail the extraction.
            Logger.w(TAG, "$videoId: WEB_REMIX request failed: ${error.message}")
            return none
        }
    val (player, playerId, cpn) = response
    if (player.playabilityStatus.status != "OK") {
        Logger.w(TAG, "$videoId: WEB_REMIX response not valid: ${player.playabilityStatus.status}")
        return none
    }
    val formats = player.streamingData?.adaptiveFormats.orEmpty()
    if (formats.isEmpty()) return none

    class Parts(
        val format: PlayerResponse.StreamingData.Format,
        val baseUrl: String,
        val signature: String?,
        val signatureParameter: String,
    )
    val parts =
        formats.mapNotNull { format ->
            val cipherQuery = format.signatureCipher?.let { parseQueryString(it) }
            val baseUrl = format.url ?: cipherQuery?.get("url") ?: return@mapNotNull null
            Parts(format, baseUrl, cipherQuery?.get("s"), cipherQuery?.get("sp") ?: "signature")
        }
    val signatures = parts.mapNotNull { it.signature }.distinct()
    val nParameters = parts.mapNotNull { URLBuilder(it.baseUrl).parameters["n"] }.distinct()

    var decodedBy: String? = null
    var solvedSignatures = emptyMap<String, String>()
    var solvedN = emptyMap<String, String>()
    if (signatures.isNotEmpty() || nParameters.isNotEmpty()) {
        val local =
            if (cipher == NativeCipher.LOCAL) {
                try {
                    engine.decode(playerId, signatures, nParameters)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (error: Exception) {
                    Logger.w(TAG, "$videoId: local decode failed: ${error.message}")
                    null
                }
            } else {
                null
            }
        if (local != null && local.signatures.keys.containsAll(signatures) && local.nParameters.keys.containsAll(nParameters)) {
            solvedSignatures = local.signatures
            solvedN = local.nParameters
            decodedBy = "local"
        } else {
            val remote =
                ytMusic.pipePipeDecode(playerId, signatures, nParameters)
                    ?: return null.also { Logger.w(TAG, "$videoId: WEB_REMIX links could not be decoded") }
            solvedSignatures = remote.first
            solvedN = remote.second
            decodedBy = "pipepipe.dev"
        }
    }
    val playable =
        parts.mapNotNull { part ->
            val url = URLBuilder(part.baseUrl)
            if (part.signature != null) {
                url.parameters[part.signatureParameter] = solvedSignatures[part.signature] ?: return@mapNotNull null
            }
            url.parameters["n"]?.let { n -> url.parameters["n"] = solvedN[n] ?: return@mapNotNull null }
            url.parameters["cpn"] = cpn
            part.format.copy(url = url.buildString(), signatureCipher = null)
        }
    Logger.d(TAG, "$videoId: WEB_REMIX itags ${playable.map { it.itag }} (decoded by ${decodedBy ?: "none"})")
    return WebRemixFormats(playable, decodedBy)
}

private const val CPN_ALPHABET = "abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789-_"
