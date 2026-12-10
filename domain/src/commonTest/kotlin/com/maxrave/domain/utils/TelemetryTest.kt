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
