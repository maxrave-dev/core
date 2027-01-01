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

package com.maxrave.domain.mediaservice.automix

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * A synthetic track with every answer known: 2 s of silence, 16 quiet bars of a 120 BPM kick
 * (accented on each bar's first beat) over a sustained A minor chord, 16 bars with the kick 15 dB
 * louder, then silence again. A Python mirror of the analyzer reads it as 120 BPM, sound from
 * 2000 to 65990 ms and a +8.2 dB rise at 34000 ms.
 */
class TrackStructureAnalyzerTest {
    private val rate = TrackStructureAnalyzer.SAMPLE_RATE
    private val beatSeconds = 0.5
    private val leadSeconds = 2.0
    private val bars = 32
    private val quietBars = 16

    /**
     * [restBeats]: beats where the kick and the chord's bass note (110 Hz) stop, as in the rest that
     * splits a house drop in two; the low band there falls about 16 dB under an ordinary beat.
     * [swaySeconds]: how far the beat runs ahead and falls behind, as it does when nobody plays to a click.
     */
    private fun synth(
        restBeats: Set<Int> = emptySet(),
        swaySeconds: Double = 0.0,
    ): ShortArray {
        val musicSeconds = bars * 4 * beatSeconds
        val total = ((leadSeconds * 2 + musicSeconds) * rate).toInt()
        val pcm = ShortArray(total)
        val chord = doubleArrayOf(110.0, 220.0, 261.63, 329.63)
        for (i in pcm.indices) {
            val t = i.toDouble() / rate - leadSeconds
            if (t < 0 || t >= musicSeconds) continue
            val played = (t + swaySeconds * sin(2 * PI * t / 30)).coerceAtLeast(0.0)
            val beat = (played / beatSeconds).toInt()
            val sinceBeat = played - beat * beatSeconds
            val loud = beat / 4 >= quietBars
            val accent = if (beat % 4 == 0) 1.0 else 0.6
            val kick =
                if (beat in restBeats) {
                    0.0
                } else {
                    (if (loud) 0.6 else 0.1) * accent * exp(-sinceBeat * 30) * sin(2 * PI * 50.0 * sinceBeat)
                }
            // Quiet enough that the louder kick makes an 8 dB rise, well past the 6 dB a drop needs.
            val pad = chord.sumOf { if (beat in restBeats && it < 200) 0.0 else 0.015 * sin(2 * PI * it * t) }
            pcm[i] = ((kick + pad) * 32767).toInt().coerceIn(-32768, 32767).toShort()
        }
        return pcm
    }

    @Test
    fun `reads tempo, silent edges, the intro and where the music ends`() {
        val structure = assertNotNull(TrackStructureAnalyzer.analyze(synth()))

        assertTrue(abs(structure.bpm - 120.0) < 1.0, "bpm ${structure.bpm}")
        assertTrue(abs(structure.firstSoundMs - 2_000) <= 50, "first sound ${structure.firstSoundMs}")
        val musicEndMs = ((leadSeconds + bars * 4 * beatSeconds) * 1000).toLong()
        assertTrue(abs(structure.lastSoundMs - musicEndMs) <= 100, "last sound ${structure.lastSoundMs}")
        // The last bar has no beat after it; the closing bar line is extrapolated one bar on.
        assertTrue(abs(structure.musicEndMs - musicEndMs) <= 100, "music end ${structure.musicEndMs}")

        // The quiet half is the intro: 8 dB under the loud half, which is the only chorus and runs to
        // the end, so there is no outro to cut.
        val introEndMs = ((leadSeconds + quietBars * 4 * beatSeconds) * 1000).toLong()
        val introEnd = assertNotNull(structure.introEndMs)
        assertTrue(abs(introEnd - introEndMs) <= 100, "intro ends $introEnd, expected $introEndMs")
        assertTrue(structure.downbeatsMs.any { abs(it - introEndMs) <= 100 }, "no bar line where the intro ends")
        // The loud half is the last drop: it starts where the intro ends and runs to the end.
        val dropStart = assertNotNull(structure.lastChorusStartMs)
        assertTrue(abs(dropStart - introEndMs) <= 100, "last drop starts $dropStart, expected $introEndMs")
        assertNull(structure.lastChorusEndMs)
        // Every beat of the drop keeps its kick, so nothing splits it.
        assertNull(structure.lastDropSecondHalfMs)
    }

    @Test
    fun `a rest in the drop marks where its second half starts`() {
        // The kick stops for the last two beats of the drop's eighth bar (beats 94-95), as house drops
        // rest between their two 8-bar halves; the second half starts on beat 96.
        val structure = assertNotNull(TrackStructureAnalyzer.analyze(synth(restBeats = setOf(94, 95))))

        val expected = ((leadSeconds + 96 * beatSeconds) * 1000).toLong()
        val secondHalf = assertNotNull(structure.lastDropSecondHalfMs)
        assertTrue(abs(secondHalf - expected) <= 100, "second half $secondHalf, expected $expected")
    }

    @Test
    fun `an even beat gives one grid for the whole track, and music played by hand gives none`() {
        // The Python mirror reads 120 BPM with a bar line at 6 ms: the first kick comes at 2 s, four beats in.
        val grid = assertNotNull(assertNotNull(TrackStructureAnalyzer.analyze(synth())).grid)
        assertEquals(500.0, grid.beatMs, 1e-6)
        assertTrue(abs(grid.barNear(2_000.0) - 2_000) <= 12, "bar line at ${grid.barNear(2_000.0)}")

        assertNull(assertNotNull(TrackStructureAnalyzer.analyze(synth(swaySeconds = 0.4))).grid)
    }

    @Test
    fun `too little sound is not analysed`() {
        assertNull(TrackStructureAnalyzer.analyze(ShortArray(rate * 60)))
    }

    @Test
    fun `stored results round trip, and an empty file reads as unusable`() {
        val structure = assertNotNull(TrackStructureAnalyzer.analyze(synth()))
        assertEquals(structure, TrackStructure.decode(structure.encode()))
        assertNull(TrackStructure.decode(""))
    }
}
