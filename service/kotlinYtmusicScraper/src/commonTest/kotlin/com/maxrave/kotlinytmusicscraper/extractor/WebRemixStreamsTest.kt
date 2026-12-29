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

package com.maxrave.kotlinytmusicscraper.extractor

import kotlin.test.Test
import kotlin.test.assertEquals

private const val WEB_REMIX_URL = "https://music.youtube.com/youtubei/v1/player?prettyPrint=false"

private fun player(vararg itags: Int) =
    """{"videoDetails":{"videoId":"a"},"streamingData":{"adaptiveFormats":[${itags.joinToString { """{"itag":$it}""" }}]}}"""

class WebRemixStreamsTest {
    @Test
    fun streamsAreRemovedWithoutPremium() {
        assertEquals(
            """{"videoDetails":{"videoId":"a"}}""",
            withoutUnplayableWebRemixStreams(WEB_REMIX_URL, player(140, 251, 137)),
        )
    }

    @Test
    fun premiumResponseIsKept() {
        for (itag in listOf(141, 774)) {
            val body = player(251, itag)
            assertEquals(body, withoutUnplayableWebRemixStreams(WEB_REMIX_URL, body))
        }
    }

    @Test
    fun responseWithoutStreamsIsKept() {
        val body = """{"playabilityStatus":{"status":"LOGIN_REQUIRED"}}"""
        assertEquals(body, withoutUnplayableWebRemixStreams(WEB_REMIX_URL, body))
    }

    @Test
    fun otherClientsAreKept() {
        val body = player(140, 251)
        assertEquals(body, withoutUnplayableWebRemixStreams("https://www.youtube.com/youtubei/v1/player", body))
    }
}
