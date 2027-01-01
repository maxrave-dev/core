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

package com.maxrave.kotlinytmusicscraper

import com.sun.net.httpserver.HttpServer
import io.ktor.client.statement.bodyAsText
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.onSubscription
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import java.net.InetAddress
import java.net.InetSocketAddress
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Duration.Companion.seconds

/** Out of the real answer to somebody who is not signed in (Home, 2027-01-02). */
private const val GUEST =
    """{"responseContext":{"serviceTrackingParams":[{"service":"GFEEDBACK","params":[{"key":"browse_id","value":"FEmusic_home"},{"key":"browse_id_prefix","value":""},{"key":"logged_in","value":"0"}]}]}}"""

private const val GUEST_PAGE = "/youtubei/v1/browse"

class SignInRefusedTest {
    private val answers =
        mapOf(
            GUEST_PAGE to (200 to GUEST),
            "/youtubei/v1/next" to (200 to GUEST),
            "/youtubei/v1/account/account_menu" to (200 to GUEST),
            "/signed-in/next" to (200 to GUEST.replace("\"logged_in\",\"value\":\"0\"", "\"logged_in\",\"value\":\"1\"")),
            "/401/browse" to (401 to "{}"),
            "/403/next" to (403 to "{}"),
        )
    private val server =
        HttpServer.create(InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0).apply {
            createContext("/") { exchange ->
                val (status, text) = answers.getValue(exchange.requestURI.path)
                val bytes = text.toByteArray()
                exchange.sendResponseHeaders(status, bytes.size.toLong())
                exchange.responseBody.use { it.write(bytes) }
            }
            start()
        }
    private val ytmusic = Ytmusic().apply { cookie = "SAPISID=a; __Secure-3PAPISID=b" }

    @AfterTest
    fun stop() = server.stop(0)

    private suspend fun ask(path: String) =
        runCatching { ytmusic.initPlayback("http://127.0.0.1:${server.address.port}$path", "cpn", null, null) }

    /** The first [count] things made known while [asking] runs. */
    private fun noticed(count: Int, asking: suspend () -> Unit): List<Boolean> =
        runBlocking {
            val listening = CompletableDeferred<Unit>()
            val heard = async { ytmusic.signInRefused.onSubscription { listening.complete(Unit) }.take(count).toList() }
            listening.await()
            asking()
            withTimeout(5.seconds) { heard.await() }
        }

    @Test
    fun `a guest's answer and a refusal are noticed and pages told apart`() =
        assertEquals(
            listOf(true, false, true, false),
            noticed(4) { listOf(GUEST_PAGE, "/youtubei/v1/next", "/401/browse", "/403/next").forEach { ask(it) } },
        )

    /** None of these is a page, so the one thing noticed can only come from the page asked for last. */
    @Test
    fun `a good answer, the question about the sign-in and a guest's own request are not`() =
        assertEquals(
            listOf(true),
            noticed(1) {
                ask("/signed-in/next")
                ask("/youtubei/v1/account/account_menu")
                ytmusic.cookie = null
                ask("/youtubei/v1/next")
                ytmusic.cookie = "SAPISID=a; __Secure-3PAPISID=b"
                ask(GUEST_PAGE)
            },
        )

    @Test
    fun `the answer can still be read by whoever asked`() {
        var read = ""
        noticed(1) { read = ask(GUEST_PAGE).getOrThrow().bodyAsText() }
        assertEquals(GUEST, read)
    }
}
