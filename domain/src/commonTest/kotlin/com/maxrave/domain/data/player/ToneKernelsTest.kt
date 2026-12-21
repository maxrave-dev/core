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

package com.maxrave.domain.data.player

import kotlin.math.abs
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * The effect kernels against ffmpeg 8 running the very strings `MpvEffectGraphs` hands to mpv: one
 * setting has to sound the same on the phones, which run these kernels, and on desktop, which runs the
 * filters. Each expected array is left, right at [CHECKED] of [material], 48 kHz.
 */
class ToneKernelsTest {
    @Test
    fun `crossfeed matches the aeval expression desktop runs`() {
        val expected =
            mapOf(
                CrossfeedLevel.LIGHT to
                    doubleArrayOf(
                        0.008610853, 0.364827750, 0.201955969, 0.374961141, 0.313967735, 0.437618765, 0.400331573, 0.335030102,
                        0.371390460, 0.232209421, 0.048376161, 0.191131931, 0.096423529, -0.181220850, -0.606199051, -0.270272694,
                    ),
                CrossfeedLevel.MEDIUM to
                    doubleArrayOf(
                        0.012298885, 0.344142095, 0.198572113, 0.353345133, 0.294739424, 0.452766419, 0.366206078, 0.353879772,
                        0.321035210, 0.272628424, 0.102415164, 0.127308342, 0.035976280, -0.118876538, -0.545287602, -0.310620883,
                    ),
                CrossfeedLevel.STRONG to
                    doubleArrayOf(
                        0.013751803, 0.332120960, 0.195294130, 0.340987378, 0.284441858, 0.459456558, 0.348261083, 0.360368179,
                        0.295620896, 0.291077756, 0.126374072, 0.096326852, 0.007882764, -0.088645356, -0.513494382, -0.328779422,
                    ),
            )
        expected.forEach { (level, samples) ->
            assertMatches(samples, render(EffectStage.HEADPHONE, AudioEffects.NONE.copy(crossfeed = level)), 1e-8, "$level")
        }
    }

    @Test
    fun `night mode matches acompressor`() {
        val expected =
            mapOf(
                NightLevel.LIGHT to
                    doubleArrayOf(
                        0.0, 0.432519906, 0.217317150, 0.441367855, 0.312038652, 0.304933205, 0.409400600, 0.226991189,
                        0.430834967, 0.081175199, -0.094843526, 0.314533298, 0.224637232, -0.302754976, -0.638333787, -0.112781426,
                    ),
                NightLevel.MEDIUM to
                    doubleArrayOf(
                        0.0, 0.428553035, 0.214236679, 0.435111463, 0.272702539, 0.266492816, 0.358276618, 0.198645618,
                        0.377312225, 0.071090783, -0.082972039, 0.275163423, 0.196361689, -0.264646593, -0.557478215, -0.098495786,
                    ),
                NightLevel.STRONG to
                    doubleArrayOf(
                        0.0, 0.419761932, 0.208782288, 0.424033677, 0.235597116, 0.230232322, 0.309947727, 0.171849780,
                        0.326656128, 0.061546481, -0.071755607, 0.237965927, 0.169680438, -0.228686921, -0.481291254, -0.085035000,
                    ),
            )
        expected.forEach { (level, samples) ->
            assertMatches(samples, render(EffectStage.HEADPHONE, AudioEffects.NONE.copy(night = level)), 1e-8, "$level")
        }
    }

    @Test
    fun `chorus and flanger match the flanger filter`() {
        // ffmpeg keeps its sweep in a table of 32-bit floats, hence the wider tolerance: measured up to 3.5e-5 (about -89 dB).
        assertMatches(
            doubleArrayOf(
                0.0, 0.280490328, 0.142364954, 0.289141075, 0.260109107, 0.254186150, 0.284841913, 0.303510279,
                0.530481242, 0.145666748, -0.368942364, 0.319930016, 0.459882495, -0.227411383, -0.547270354, -0.244634957,
            ),
            render(EffectStage.COLOUR, AudioEffects.NONE.copy(modulation = CHORUS)),
            1e-4,
            "chorus",
        )
        assertMatches(
            doubleArrayOf(
                0.0, 0.280490328, 0.142364954, 0.289141075, 0.345775320, 0.346059365, 0.263032978, 0.323201513,
                0.428739954, 0.165264622, -0.100576553, 0.415522729, 0.195623005, -0.377954587, -0.464653341, 0.008891908,
            ),
            render(EffectStage.COLOUR, AudioEffects.NONE.copy(modulation = CHORUS.copy(type = ModulationType.FLANGER))),
            1e-4,
            "flanger",
        )
    }

    @Test
    fun `crossfeed never leaves full scale when both channels flip at once`() {
        // Opposite full-scale channels changing sign are the high-boost's worst case: 1.33 without the limit.
        val flipping = List(9_600) { if ((it / 40) % 2 == 0) 1.0 to -1.0 else -1.0 to 1.0 }
        CrossfeedLevel.entries.forEach { level ->
            val peak = peakOf(render(EffectStage.HEADPHONE, AudioEffects.NONE.copy(crossfeed = level), flipping))
            assertTrue(peak in 0.95..1.0, "$level peaked at $peak")
        }
    }

    @Test
    fun `crossfeed leaves a centred signal at its level and gives one side to the other ear`() {
        val centred = List(9_600) { i -> (0.5 * sin(0.02 * i)).let { it to it } }
        val oneSided = List(9_600) { i -> 0.5 * sin(0.02 * i) to 0.0 }
        CrossfeedLevel.entries.forEach { level ->
            val effects = AudioEffects.NONE.copy(crossfeed = level)
            assertEquals(0.5, peakOf(render(EffectStage.HEADPHONE, effects, centred).drop(4_800)), 0.06, "$level centred")
            val right = render(EffectStage.HEADPHONE, effects, oneSided).drop(4_800).maxOf { abs(it.second) }
            assertTrue(right > 0.1, "$level gave the right ear $right")
        }
    }

    @Test
    fun `night mode keeps full scale below full scale and turns anything hotter down`() {
        val full = List(48_000) { i -> sin(0.05 * i) to sin(0.05 * i + 0.4) }
        val hot = full.map { (l, r) -> 4 * l to 4 * r }
        NightLevel.entries.forEach { level ->
            val effects = AudioEffects.NONE.copy(night = level)
            assertTrue(peakOf(render(EffectStage.HEADPHONE, effects, full)) < 1.0, "$level")
            assertTrue(peakOf(render(EffectStage.HEADPHONE, effects, hot)) < 4.0, "$level above full scale")
        }
    }

    @Test
    fun `night mode lifts quiet music more than loud music`() {
        val loud = List(48_000) { i -> sin(0.05 * i).let { it to it } }
        val quiet = loud.map { (l, r) -> l * 0.03 to r * 0.03 }
        val levels =
            NightLevel.entries.map { level ->
                val effects = AudioEffects.NONE.copy(night = level)
                val lifted = peakOf(render(EffectStage.HEADPHONE, effects, quiet).drop(24_000)) / 0.03
                val held = peakOf(render(EffectStage.HEADPHONE, effects, loud).drop(24_000))
                lifted / held
            }
        assertTrue(levels[0] > 1.5 && levels[1] > levels[0] && levels[2] > levels[1], "$levels")
    }

    @Test
    fun `distortion keeps a middling sample at its size and never passes full scale`() {
        listOf(0.01f, 0.3f, 1f).forEach { amount ->
            val effects = AudioEffects.NONE.copy(distortion = amount)
            assertEquals(0.35 to -0.35, render(EffectStage.COLOUR, effects, listOf(0.35 to -0.35)).single().rounded(), "at $amount")
            assertTrue(peakOf(render(EffectStage.COLOUR, effects, listOf(1.0 to -1.0))) <= 1.0, "at $amount")
        }
    }

    @Test
    fun `balance only turns the other side down`() {
        val rightOnly = listOf(0.0 to 0.8)
        assertEquals(listOf(0.0 to 0.8), render(EffectStage.OUTPUT, mix(mono = false, balance = 0.5f), rightOnly))
        assertEquals(listOf(0.0 to 0.4), render(EffectStage.OUTPUT, mix(mono = false, balance = -0.5f), rightOnly))
        assertEquals(listOf(0.0 to 0.0), render(EffectStage.OUTPUT, mix(mono = false, balance = -1f), rightOnly))
        // Mono brings it to both ears, at half its level each, before the balance.
        assertEquals(listOf(0.4 to 0.4), render(EffectStage.OUTPUT, mix(mono = true, balance = 0f), rightOnly))
        assertEquals(listOf(0.2 to 0.4), render(EffectStage.OUTPUT, mix(mono = true, balance = 0.5f), rightOnly))
        // A one-channel track arrives as two equal ones.
        assertEquals(listOf(0.4 to 0.8), render(EffectStage.OUTPUT, mix(mono = true, balance = 0.5f), listOf(0.8 to 0.8), channels = 1))
    }

    @Test
    fun `nothing switched on is a bypass and so is a centred stereo mix`() {
        EffectStage.entries.forEach { stage ->
            val kernel = StereoEffectKernel(stage).apply { configure(48_000, 2) }
            kernel.sync(AudioEffects.NONE)
            assertTrue(kernel.isBypassed, "$stage")
        }
        assertTrue(OutputMix(mono = false, balance = 0f).isNeutral)
        assertFalse(OutputMix(mono = true, balance = 0f).isNeutral)
    }

    @Test
    fun `a one-channel track has no other side to cross`() {
        val kernel = StereoEffectKernel(EffectStage.HEADPHONE).apply { configure(48_000, 1) }
        kernel.sync(AudioEffects.NONE.copy(crossfeed = CrossfeedLevel.STRONG))
        assertTrue(kernel.isBypassed)
    }

    @Test
    fun `a flush forgets everything like a kernel that never played`() {
        val cases =
            listOf(
                EffectStage.COLOUR to AudioEffects.NONE.copy(modulation = CHORUS.copy(type = ModulationType.FLANGER, mix = 1f)),
                EffectStage.HEADPHONE to AudioEffects.NONE.copy(crossfeed = CrossfeedLevel.STRONG, night = NightLevel.STRONG),
            )
        cases.forEach { (stage, effects) ->
            val used = StereoEffectKernel(stage).apply { configure(48_000, 2) }
            play(used, effects, material)
            val carriedOn = play(used, effects, material.take(200))
            used.flush()
            val flushed = play(used, effects, material.take(200))
            val fresh = render(stage, effects, material.take(200))
            assertEquals(fresh, flushed, "$stage")
            assertTrue(carriedOn != fresh, "$stage kept nothing, so this test proves nothing")
        }
    }

    @Test
    fun `switching an effect off forgets what it heard and another effect change does not`() {
        val on = AudioEffects.NONE.copy(modulation = CHORUS, night = NightLevel.STRONG)
        val kernel = StereoEffectKernel(EffectStage.COLOUR).apply { configure(48_000, 2) }
        play(kernel, on, material)
        play(kernel, AudioEffects.NONE, material.take(10))
        assertEquals(render(EffectStage.COLOUR, on, material.take(200)), play(kernel, on, material.take(200)))

        // A new object with the same chorus: the sweep and its history go on.
        val touched = StereoEffectKernel(EffectStage.COLOUR).apply { configure(48_000, 2) }
        val untouched = StereoEffectKernel(EffectStage.COLOUR).apply { configure(48_000, 2) }
        play(touched, on, material)
        play(untouched, on, material)
        assertEquals(play(untouched, on, material), play(touched, on.copy(output = OutputMix(true, 0.2f)), material))
    }

    @Test
    fun `configure only rebuilds for another format`() {
        val kernel = StereoEffectKernel(EffectStage.COLOUR)
        assertTrue(kernel.configure(48_000, 2))
        assertFalse(kernel.configure(48_000, 2))
        assertTrue(kernel.configure(44_100, 2))
        assertTrue(kernel.configure(44_100, 1))
    }

    @Test
    fun `settings out of range or broken land inside what the filter accepts`() {
        listOf(Float.NaN, -1f, 0f, 50f, Float.POSITIVE_INFINITY).forEach { value ->
            ModulationType.entries.forEach { type ->
                val flanger = ModulationEffect(type, speedHz = value, depth = value, mix = value).flanger
                assertTrue(flanger.delayMs in 0.0..30.0 && flanger.depthMs in 0.0..10.0, "$flanger")
                assertTrue(flanger.widthPercent in 0.0..100.0 && flanger.speedHz in 0.1..10.0, "$flanger")
            }
            val mix = OutputMix(mono = false, balance = value)
            assertTrue(mix.leftGain in 0.0..1.0 && mix.rightGain in 0.0..1.0, "$mix")
            assertTrue(Distortion.drive(value) in 0.1..12.0)
        }
        assertEquals(CrossfeedLevel.MEDIUM, CrossfeedLevel.fromStored("FUTURE"))
        assertEquals(NightLevel.MEDIUM, NightLevel.fromStored(""))
        assertEquals(ModulationType.CHORUS, ModulationType.fromStored(""))
    }

    private fun mix(
        mono: Boolean,
        balance: Float,
    ) = AudioEffects.NONE.copy(output = OutputMix(mono, balance))

    private fun render(
        stage: EffectStage,
        effects: AudioEffects,
        input: List<Pair<Double, Double>> = material,
        channels: Int = 2,
    ): List<Pair<Double, Double>> = play(StereoEffectKernel(stage).apply { configure(48_000, channels) }, effects, input)

    private fun play(
        kernel: StereoEffectKernel,
        effects: AudioEffects,
        input: List<Pair<Double, Double>>,
    ): List<Pair<Double, Double>> {
        kernel.sync(effects)
        return input.map { (left, right) ->
            kernel.process(left, right)
            kernel.left to kernel.right
        }
    }

    private fun peakOf(frames: List<Pair<Double, Double>>): Double = frames.maxOf { (left, right) -> maxOf(abs(left), abs(right)) }

    private fun Pair<Double, Double>.rounded(): Pair<Double, Double> {
        fun round(x: Double) = kotlin.math.round(x * 1e9) / 1e9
        return round(first) to round(second)
    }

    private fun assertMatches(
        expected: DoubleArray,
        actual: List<Pair<Double, Double>>,
        tolerance: Double,
        what: String,
    ) {
        CHECKED.forEachIndexed { i, frame ->
            assertEquals(expected[i * 2], actual[frame].first, tolerance, "$what, left at $frame")
            assertEquals(expected[i * 2 + 1], actual[frame].second, tolerance, "$what, right at $frame")
        }
    }

    private companion object {
        val CHORUS = ModulationEffect(ModulationType.CHORUS, speedHz = 0.8f, depth = 0.4f, mix = 0.5f)
        val CHECKED = intArrayOf(0, 1, 500, 1_500, 3_000, 4_800, 7_000, 9_599)
        val material = List(9_600) { i -> 0.6 * sin(0.03 * i) + 0.3 * sin(0.71 * i) to 0.5 * sin(0.05 * i + 1) }
    }
}
