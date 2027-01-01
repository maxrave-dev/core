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

package com.maxrave.domain.utils

import com.maxrave.domain.data.player.PlayerError
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class TelemetryTest {
    private class RecordingSink : TelemetrySink {
        val counts = mutableListOf<Pair<String, Map<String, String>>>()

        override fun count(
            name: String,
            attributes: Map<String, String>,
        ) {
            counts += name to attributes
        }
    }

    private val sink = RecordingSink()

    private fun install() {
        Telemetry.sink = sink
        Telemetry.enabled = true
    }

    @AfterTest
    fun reset() {
        Telemetry.sink = null
        Telemetry.enabled = false
        Telemetry.appPersona = emptyMap()
    }

    @Test
    fun everyEventGoesOutWithThePersonaAndVersion() {
        install()
        Telemetry.appPersona = mapOf("yt_region" to "VN")
        Telemetry.event("screen", "screen" to "replay_mix")
        Telemetry.event("screen", "screen" to "replay_mix")

        assertEquals(2, sink.counts.size)
        assertTrue(sink.counts.all { (name, attrs) -> name == "screen" && attrs["screen"] == "replay_mix" })
        assertTrue(sink.counts.all { it.second["yt_region"] == "VN" && it.second["tv"] == Telemetry.VERSION })
    }

    @Test
    fun nothingLeavesWhileTheSwitchIsOff() {
        install()
        Telemetry.enabled = false
        Telemetry.event("screen", "screen" to "wrapped")
        assertTrue(sink.counts.isEmpty())
    }

    @Test
    fun playerErrorTagsCarryOnlyWhatIsKnown() {
        Telemetry.appPersona = mapOf("yt_region" to "VN")
        val bare = Telemetry.playerErrorTags(PlayerError(2004, "ERROR_CODE_IO_BAD_HTTP_STATUS", null))
        assertEquals("VN", bare["yt_region"])
        assertEquals("2004", bare["error_code"])
        assertTrue("http_code" !in bare && "source" !in bare)

        val full = Telemetry.playerErrorTags(PlayerError(2004, "ERROR_CODE_IO_BAD_HTTP_STATUS", null, httpCode = 403, source = "BravePipe"))
        assertEquals("403", full["http_code"])
        assertEquals("BravePipe", full["source"])
    }
}
