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

import com.maxrave.domain.data.player.Crossfeed
import com.maxrave.domain.data.player.CrossfeedLevel
import com.maxrave.domain.data.player.ModulationEffect
import com.maxrave.domain.data.player.ModulationType
import com.maxrave.domain.data.player.NightLevel
import com.maxrave.domain.data.player.OutputMix
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The strings handed to mpv. What they sound like is checked in the domain's ToneKernelsTest, whose
 * numbers come from ffmpeg running these same strings.
 */
class ToneGraphsTest {
    @Test
    fun crossfeedQuotesTheDomainAndLeavesOtherLayoutsAlone() {
        CrossfeedLevel.entries.forEach { level ->
            val graph = crossfeedGraph(level)
            assertTrue(graph.startsWith("aeval=exprs='if(eq(nb_in_channels,2),"))
            assertTrue(graph.endsWith(",val(ch))':c=same"))
            assertTrue(graph.contains("st(4,exp(-2*PI*${level.cutoffHz}/s))"))
            assertTrue(graph.contains("st(5,exp(-2*PI*${Crossfeed.highCutoffHz(level)}/s))"))
            // The previous input is read by the high-boost before it is replaced.
            val read = graph.indexOf("ld(5)*ld(1)")
            assertTrue(read >= 0 && graph.indexOf("st(1,val(ch))") > read)
        }
    }

    @Test
    fun nightModeSpellsOutEveryArgumentTheKernelAssumes() {
        assertEquals(
            "acompressor=threshold=-26.0dB:ratio=2.0:attack=0.01:release=400.0:makeup=9.4dB:knee=2.82843:detection=peak:link=maximum",
            nightGraph(NightLevel.MEDIUM),
        )
    }

    @Test
    fun chorusAndFlangerDifferInDelayFeedbackAndPhase() {
        val chorus = flangerGraph(ModulationEffect(ModulationType.CHORUS, 0.5f, 0.5f, 0.5f).flanger)
        val flanger = flangerGraph(ModulationEffect(ModulationType.FLANGER, 0.5f, 0.5f, 0.5f).flanger)
        assertEquals("flanger=delay=18.0:depth=3.5:regen=0.0:width=50.0:speed=0.5:shape=sinusoidal:phase=50.0:interp=linear", chorus)
        assertEquals("flanger=delay=1.0:depth=2.75:regen=40.0:width=50.0:speed=0.5:shape=sinusoidal:phase=25.0:interp=linear", flanger)
    }

    @Test
    fun monoAndBalanceReadTheLastChannelSoOneChannelTracksWork() {
        assertEquals(
            "aformat=channel_layouts=mono|stereo,aeval=exprs='val(0)*1.0|val(nb_in_channels-1)*0.5':c=stereo",
            outputMixGraph(OutputMix(mono = false, balance = -0.5f)),
        )
        assertEquals(
            "aformat=channel_layouts=mono|stereo,aeval=exprs='(val(0)+val(nb_in_channels-1))/2*0.75|(val(0)+val(nb_in_channels-1))/2*1.0':c=stereo",
            outputMixGraph(OutputMix(mono = true, balance = 0.25f)),
        )
    }

    @Test
    fun brokenSettingsNeverBecomeNumbersFfmpegRefuses() {
        val graphs =
            listOf(
                distortionGraph(Float.NaN),
                flangerGraph(ModulationEffect(ModulationType.CHORUS, Float.NaN, Float.NaN, Float.POSITIVE_INFINITY).flanger),
                outputMixGraph(OutputMix(mono = true, balance = Float.NaN)),
            )
        graphs.forEach {
            assertFalse(it, it.contains("NaN"))
            assertFalse(it, it.contains("Infinity"))
        }
    }

    @Test
    fun outputsAreKeyedByTheSystemsOwnId() {
        val json =
            """[{"name":"auto","description":"Autoselect device"},
               {"name":"wasapi/{1234}","description":"Speakers"},
               {"name":"openal/Other","description":"Other"}]"""
        val outputs = parseAudioOutputs(json, driver = "wasapi", activeDevice = "wasapi/{1234}")
        assertEquals(listOf("default", "{1234}"), outputs.map { it.key })
    }
}
