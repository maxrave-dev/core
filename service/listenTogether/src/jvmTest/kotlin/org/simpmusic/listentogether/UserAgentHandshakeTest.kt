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

package org.simpmusic.listentogether

import java.net.InetAddress
import java.net.ServerSocket
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Captures bytes from the production Ktor/OkHttp transport, without a public server or mock engine. */
class UserAgentHandshakeTest {
    @Test
    fun upgradeRequestContainsExactlyOneApplicationUserAgent() {
        val userAgent = "SimpMusic/2.1.0 (com.maxrave.simpmusic; Test OS 1)"
        ServerSocket(0, 1, InetAddress.getByName("127.0.0.1")).use { server ->
            server.soTimeout = 10_000
            val client =
                ListenTogetherClient(
                    clientVersion = "test",
                    userAgent = userAgent,
                    serverUrl = { "ws://127.0.0.1:${server.localPort}/ws" },
                )
            try {
                client.connect()
                server.accept().use { socket ->
                    socket.soTimeout = 10_000
                    val reader = socket.getInputStream().bufferedReader(Charsets.ISO_8859_1)
                    val requestLine = reader.readLine()
                    val headers = mutableListOf<Pair<String, String>>()
                    while (true) {
                        val line = reader.readLine() ?: error("Connection closed before headers completed")
                        if (line.isEmpty()) break
                        headers += line.substringBefore(':') to line.substringAfter(':').trim()
                    }
                    assertEquals("GET /ws HTTP/1.1", requestLine)
                    assertTrue(
                        headers.any { (name, value) ->
                            name.equals("Upgrade", ignoreCase = true) && value.equals("websocket", ignoreCase = true)
                        },
                    )
                    assertEquals(
                        listOf(userAgent),
                        headers.filter { it.first.equals("User-Agent", ignoreCase = true) }.map { it.second },
                    )
                }
            } finally {
                client.release()
            }
        }
    }
}
