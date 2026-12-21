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

package com.maxrave.ktorext.network

import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.engine.HttpClientEngineConfig
import io.ktor.client.engine.HttpClientEngineFactory
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.content.ByteArrayContent
import io.ktor.http.isSuccess
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeSource

sealed interface DohProbeResult {
    /** The server answered a real DNS question; [millis] is the round trip. */
    data class Works(
        val millis: Long,
    ) : DohProbeResult

    data class Failed(
        val reason: DohProbeFailure,
    ) : DohProbeResult
}

enum class DohProbeFailure {
    /** No connection could be made (wrong host, blocked, no network). */
    UNREACHABLE,

    /** Something answered, but not with a DNS message: not a DNS-over-HTTPS endpoint. */
    NOT_DOH,

    /** A DNS message came back without an address for the test name. */
    NO_ANSWER,

    /** No answer within [DohProbe.TIMEOUT]. */
    TIMEOUT,
}

/**
 * Asks one DNS-over-HTTPS endpoint one real question and times the answer: the "ping" Secure DNS
 * shows beside each provider. It is the same request Secure DNS makes when it is on (RFC 8484, a POST
 * of a DNS wire-format query as `application/dns-message`), not an ICMP ping: an app cannot send ICMP
 * on iOS, and a server that answers ping need not answer DNS.
 *
 * It goes through a plain client, outside the app's own Secure DNS and proxy, so a broken current
 * choice cannot make every other provider look broken too. iOS is the exception: its encrypted DNS
 * is set process-wide, so finding the endpoint's own address goes through the current choice there.
 */
object DohProbe {
    const val TEST_HOST = "music.youtube.com"
    val TIMEOUT = 5.seconds
    private const val DNS_MESSAGE = "application/dns-message"

    suspend fun probe(url: String): DohProbeResult {
        if (!isDohUrl(url)) return DohProbeResult.Failed(DohProbeFailure.NOT_DOH)
        // "Downloaded music only" keeps the app off the internet, the test included.
        if (AppNetwork.current.offlineOnly) return DohProbeResult.Failed(DohProbeFailure.UNREACHABLE)
        val client = HttpClient(plainEngine()) { expectSuccess = false }
        return try {
            val started = TimeSource.Monotonic.markNow()
            withTimeoutOrNull(TIMEOUT) {
                val response =
                    client.post(url.trim()) {
                        header(HttpHeaders.Accept, DNS_MESSAGE)
                        setBody(ByteArrayContent(query(TEST_HOST), ContentType.parse(DNS_MESSAGE)))
                    }
                val type = response.headers[HttpHeaders.ContentType].orEmpty()
                val body: ByteArray = response.body()
                val elapsed = started.elapsedNow().inWholeMilliseconds
                when {
                    !response.status.isSuccess() || !type.startsWith(DNS_MESSAGE, ignoreCase = true) ->
                        DohProbeResult.Failed(DohProbeFailure.NOT_DOH)
                    !hasAnswer(body) -> DohProbeResult.Failed(DohProbeFailure.NO_ANSWER)
                    else -> DohProbeResult.Works(elapsed)
                }
            } ?: DohProbeResult.Failed(DohProbeFailure.TIMEOUT)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            DohProbeResult.Failed(DohProbeFailure.UNREACHABLE)
        } finally {
            client.close()
        }
    }

    /** A recursion-desired query for the A records of [host], id 0 as RFC 8484 recommends. */
    internal fun query(host: String): ByteArray {
        val out = ArrayList<Byte>(32 + host.length)
        // ID 0, flags RD, one question, no other records.
        listOf(0, 0, 1, 0, 0, 1, 0, 0, 0, 0, 0, 0).forEach { out += it.toByte() }
        host.trim('.').split('.').forEach { label ->
            val bytes = label.encodeToByteArray()
            out += bytes.size.toByte()
            bytes.forEach { out += it }
        }
        out += 0
        // QTYPE A, QCLASS IN.
        listOf(0, 1, 0, 1).forEach { out += it.toByte() }
        return out.toByteArray()
    }

    /** A response with no error code and at least one answer record. */
    internal fun hasAnswer(message: ByteArray): Boolean {
        if (message.size < 12) return false
        val isResponse = (message[2].toInt() and 0x80) != 0
        val rcode = message[3].toInt() and 0x0F
        val answers = ((message[6].toInt() and 0xFF) shl 8) or (message[7].toInt() and 0xFF)
        return isResponse && rcode == 0 && answers > 0
    }
}

/** An engine with none of the app's own network settings, for [DohProbe]. */
internal expect fun plainEngine(): HttpClientEngineFactory<HttpClientEngineConfig>
