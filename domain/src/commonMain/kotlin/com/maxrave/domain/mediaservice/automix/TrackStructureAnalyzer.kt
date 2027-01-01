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
import kotlin.math.cos
import kotlin.math.ln
import kotlin.math.ln1p
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Measures a track's tempo, bars, sections and silent edges from its own audio, for AutoMix to
 * place a transition by. Input is the whole track as mono 16-bit PCM at [SAMPLE_RATE].
 *
 * - Energy every 10 ms, full band and below 200 Hz (two 2nd-order low-passes in a row).
 * - Onset envelope: rises in log energy, the low band weighted twice, minus its trailing 0.4 s mean.
 * - Tempo from a beat-grid comb rather than autocorrelation: on trap hi-hat rolls autocorrelation
 *   locks onto the roll (146.6 / 130.9 against a real 155 / 146); the comb finds the pulse. Folded
 *   into 100-200 BPM, the range DJ tools quote.
 * - Beats from Ellis' dynamic-programming tracker; bar phase from where the bass hits and where the
 *   loudness changes from bar to bar.
 * - Sections where the mean of four bars differs from the four before by more than 3 dB, and the
 *   intro and last chorus told apart from the rest by the loudness of the parts between them.
 * - One even beat grid for the whole track, to mix it on the beat; music played by hand has none.
 * - The last drop's second half: house drops run two halves with a rest between, where the kick and
 *   bass stop for a beat or more; found as beats whose low band sits far under the drop's own.
 */
object TrackStructureAnalyzer {
    /** The samples of a track, asked for in order: a desktop reads them off a file rather than hold megabytes of them. */
    interface Pcm {
        val size: Int

        operator fun get(index: Int): Short
    }

    const val SAMPLE_RATE = 8_000
    private const val HOP = SAMPLE_RATE / 100
    private const val FPS = SAMPLE_RATE.toDouble() / HOP

    private const val SILENCE_DB = -60.0
    private const val MIN_SOUND_SECONDS = 30
    private const val LOW_BAND_HZ = 200.0
    private const val MIN_BPM = 60.0
    private const val MAX_BPM = 200.0
    private const val TIGHTNESS = 100.0
    private const val SECTION_DB = 3.0
    private const val SECTION_BARS = 4
    private const val MUSIC_END_DB = 10.0
    private const val CHORUS_DB = 2.0
    private const val MAX_INTRO_MS = 45_000L
    private const val REST_DB = 10.0
    private const val MIN_HALF_BARS = 4

    // The grid is found on energies of 2 ms: a beat that is 10 ms off is heard.
    private const val FINE = 16
    private const val FINE_PER_HOP = HOP / FINE
    private const val FINE_MS = FINE * 1000.0 / SAMPLE_RATE
    private const val WHOLE_BPM = 0.06
    private const val ON_GRID_MS = 30.0

    // Of 18 songs with an even beat the worst had 53 % of its tracked beats on the grid, and a wrong tempo leaves 19 %.
    private const val MIN_ON_GRID = 0.45

    // Where a wrong grid has 14 %, and an intro without drums still had 31 %.
    private const val MIN_ON_GRID_AT_AN_END = 0.25
    private const val STARTS_WITHIN_MS = 80.0

    fun analyze(pcm: ShortArray): TrackStructure? =
        analyze(
            object : Pcm {
                override val size = pcm.size

                override fun get(index: Int) = pcm[index]
            },
        )

    /** Null when the track has under 30 s of sound or too few beats to find a bar in. */
    fun analyze(pcm: Pcm): TrackStructure? {
        val frames = pcm.size / HOP
        val fineFull = DoubleArray(frames * FINE_PER_HOP)
        val fineLow = DoubleArray(frames * FINE_PER_HOP)
        frameEnergies(pcm, fineFull, fineLow)
        val full = coarse(fineFull)
        val low = coarse(fineLow)
        val first = full.indexOfFirst { toDb(it) > SILENCE_DB }
        val last = full.indexOfLast { toDb(it) > SILENCE_DB }
        if (first < 0 || last - first < MIN_SOUND_SECONDS * FPS) return null

        val onset = onsetEnvelope(full, low)
        val (bpm, period) = combTempo(onset, first, last)
        val beats = beatTrack(onset, period).filter { it in first..last }.toIntArray()
        if (beats.size < 4 * SECTION_BARS * 2) return null
        val downbeats = downbeats(beats, full, low)
        // One more bar line, closing the last bar: beats stop with the sound, so the bar the song
        // ends on would otherwise have no end and no level.
        val barLines = downbeats + (downbeats.last() + (period * 4).roundToInt())
        val levels = barLevels(barLines, full)
        val changes = sections(barLines, levels)
        val endBar = musicEndBar(levels)
        val musicEndMs = toMs(barLines[endBar + 1])
        val (introEnd, lastChorusStart, lastChorusEnd) = partEdges(changes.map { it.first }, levels, endBar)
        val secondHalf =
            lastChorusStart?.let { secondHalfFrame(beats, low, barLines[it], barLines[lastChorusEnd ?: (endBar + 1)], period) }
        return TrackStructure(
            bpm = (bpm * 100).roundToInt() / 100.0,
            beatMs = period / FPS * 1000,
            downbeatsMs = downbeats.map { toMs(it) },
            sections = changes.map { it.second },
            firstSoundMs = toMs(first),
            lastSoundMs = toMs(last),
            musicEndMs = musicEndMs,
            introEndMs = introEnd?.let { toMs(barLines[it]) }?.takeIf { it <= MAX_INTRO_MS },
            lastChorusStartMs = lastChorusStart?.let { toMs(barLines[it]) },
            lastChorusEndMs = lastChorusEnd?.let { toMs(barLines[it]) },
            lastDropSecondHalfMs = secondHalf?.let { toMs(it) },
            grid = steadyGrid(bpm, beats, fineFull, fineLow),
        )
    }

    /** The mean of each hop's fine energies. */
    private fun coarse(fine: DoubleArray) =
        DoubleArray(fine.size / FINE_PER_HOP) { f ->
            var sum = 0.0
            for (i in f * FINE_PER_HOP until (f + 1) * FINE_PER_HOP) sum += fine[i]
            sum / FINE_PER_HOP
        }

    /**
     * One even beat from the first second to the last, or null when the tracked [beats] do not keep to it. Hi-hats of
     * songs made on a computer stay within about 3 ms of such a grid all the way through, and only at a whole tempo:
     * at 128.01 instead of 128 they are 13 ms off by the end.
     */
    private fun steadyGrid(
        bpm: Double,
        beats: IntArray,
        fineFull: DoubleArray,
        fineLow: DoubleArray,
    ): BeatGrid? {
        val n = fineFull.size
        val kicks = rises(fineLow)
        val all = rises(fineFull)
        for (i in 0 until n) all[i] = kicks[i] + 0.5 * all[i]
        // A hit counts for a beat it is up to 6 ms away from.
        val near =
            DoubleArray(n) { i ->
                var top = 0.0
                for (j in max(0, i - 3)..min(n - 1, i + 3)) top = max(top, all[j])
                top
            }

        fun periodOf(tempo: Double) = 60_000 / tempo / FINE_MS

        /** The start of the best grid of [tempo], and how strong the hits on it are. */
        fun best(
            tempo: Double,
            step: Int,
        ): Pair<Int, Double> {
            val period = periodOf(tempo)
            var start = 0
            var top = -1.0
            for (phase in 0 until period.toInt() step step) {
                var sum = 0.0
                var count = 0
                var t = phase.toDouble()
                while (t < n) {
                    sum += near[t.toInt()]
                    count++
                    t += period
                }
                if (sum / count > top) {
                    top = sum / count
                    start = phase
                }
            }
            return start to top
        }
        val whole = bpm.roundToInt().toDouble()
        val tempo = if (abs(whole - bpm) <= WHOLE_BPM) whole else (-6..6).map { bpm + it * 0.01 }.maxBy { best(it, 2).second }
        val period = periodOf(tempo)

        // The kicks alone, laid over each other, tell to the 2 ms where the beat is.
        val loudest = kicks.sortedArray()[(n * 0.99).toInt()]
        val reach = 25
        val folded = DoubleArray(2 * reach + 1)
        val rough = best(tempo, 1).first
        var t = rough.toDouble()
        while (t < n - reach) {
            val at = t.toInt()
            if (at >= reach) for (k in folded.indices) folded[k] += min(kicks[at - reach + k], loudest)
            t += period
        }
        val beatMs = 60_000 / tempo
        val firstMs = ((rough + folded.indices.maxBy { folded[it] } - reach) * FINE_MS).mod(beatMs)

        val isOnGrid = beats.map { abs((it * 1000 / FPS - firstMs + beatMs / 2).mod(beatMs) - beatMs / 2) <= ON_GRID_MS }
        if (isOnGrid.count { it } < beats.size * MIN_ON_GRID) return null
        // Nor may the tempo be another one where the track begins or ends, which is where it is mixed.
        val third = beats.size / 3
        if (listOf(isOnGrid.take(third), isOnGrid.takeLast(third)).any { part -> part.count { it } < third * MIN_ON_GRID_AT_AN_END }) return null

        val count = ((n * FINE_MS - firstMs) / beatMs).toInt() - 1
        if (count < 4 * SECTION_BARS * 2) return null

        fun fine(beat: Int) = ((firstMs + beat * beatMs) / FINE_MS).toInt()
        val hits = DoubleArray(4)
        val jumps = DoubleArray(4)
        for (phase in 0 until 4) {
            var bars = 0
            var previous = Double.NaN
            for (beat in phase until count step 4) {
                var hit = 0.0
                for (i in max(0, fine(beat) - 10)..min(n - 1, fine(beat) + 10)) hit = max(hit, kicks[i])
                hits[phase] += hit
                bars++
                if (beat + 4 > count) continue
                var sum = 0.0
                for (i in fine(beat) until fine(beat + 4)) sum += fineFull[i]
                val level = toDb(sum / (fine(beat + 4) - fine(beat)))
                if (!previous.isNaN()) jumps[phase] += abs(level - previous)
                previous = level
            }
            hits[phase] /= bars
        }
        // As in [downbeats], and a file whose first second is on the beat begins with a bar.
        val start =
            when {
                firstMs <= STARTS_WITHIN_MS -> 0
                beatMs - firstMs <= STARTS_WITHIN_MS -> 3
                else -> -1
            }
        val mostHits = hits.max().takeIf { it > 0 } ?: 1.0
        val mostJumps = jumps.max().takeIf { it > 0 } ?: 1.0
        val bar = (0 until 4).maxBy { hits[it] / mostHits + 0.5 * jumps[it] / mostJumps + if (it == start) 0.25 else 0.0 }
        return BeatGrid(beatMs, firstMs + bar * beatMs)
    }

    /** How much louder each 2 ms is than the one 8 ms before, on a log scale. */
    private fun rises(energy: DoubleArray) =
        DoubleArray(energy.size) { i -> if (i < 4) 0.0 else max(0.0, ln1p(1000 * energy[i]) - ln1p(1000 * energy[i - 4])) }

    /**
     * The frame where the second half of the drop between [from] and [until] starts. A rest is a beat
     * whose low band (kick and bass) sits [REST_DB] under the drop's median beat: measured 17 dB under
     * on Arvenius' Want You To Stay, 27 dB on dk__IAfOXZE, while ordinary beats of a drop stay within a
     * few dB. The second half starts on the first beat after a run of rest beats; the latest run with
     * [MIN_HALF_BARS] bars of drop on both sides wins, which passes over the end of the song and a dip
     * in a build the drop run took in before the drop proper. Null when the drop has no such rest.
     */
    private fun secondHalfFrame(
        beats: IntArray,
        low: DoubleArray,
        from: Int,
        until: Int,
        period: Double,
    ): Int? {
        val inDrop = (0 until beats.size - 1).filter { beats[it] >= from && beats[it + 1] <= until }
        if (inDrop.size < 8) return null
        val beatDb =
            inDrop.associateWith { i ->
                var sum = 0.0
                for (f in beats[i] until beats[i + 1]) sum += low[f]
                toDb(sum / (beats[i + 1] - beats[i]))
            }
        val restBelow = beatDb.values.sorted()[beatDb.size / 2] - REST_DB
        val minGap = period * 4 * MIN_HALF_BARS
        for (i in inDrop.asReversed()) {
            if (beatDb.getValue(i) > restBelow) continue
            // Only the last beat of a run of rests: the half starts on the beat after the whole rest.
            if ((beatDb[i + 1] ?: Double.MAX_VALUE) <= restBelow) continue
            val next = beats[i + 1]
            if (next - from >= minGap && until - next >= minGap) return next
        }
        return null
    }

    private fun toMs(frame: Int): Long = (frame * 1000 / FPS).toLong()

    private fun toDb(energy: Double): Double = 10 * log10(energy + 1e-12)

    /** Mean square per [FINE] samples, of the signal and of its band below [LOW_BAND_HZ]. */
    private fun frameEnergies(
        pcm: Pcm,
        full: DoubleArray,
        low: DoubleArray,
    ) {
        // RBJ cookbook low-pass, Q = 1/sqrt(2), run twice for a 24 dB/octave slope.
        val w0 = 2 * PI * LOW_BAND_HZ / SAMPLE_RATE
        val alpha = sin(w0) / sqrt(2.0)
        val cosW = cos(w0)
        val a0 = 1 + alpha
        val b0 = (1 - cosW) / 2 / a0
        val b1 = (1 - cosW) / a0
        val a1 = -2 * cosW / a0
        val a2 = (1 - alpha) / a0
        var x1 = 0.0
        var x2 = 0.0
        var y1 = 0.0
        var y2 = 0.0
        var z1 = 0.0
        var z2 = 0.0
        for (f in full.indices) {
            var sumFull = 0.0
            var sumLow = 0.0
            for (j in f * FINE until (f + 1) * FINE) {
                val x = pcm[j] / 32768.0
                val y = b0 * x + b1 * x1 + b0 * x2 - a1 * y1 - a2 * y2
                x2 = x1
                x1 = x
                // Second stage, fed by the first one's output.
                val z = b0 * y + b1 * y1 + b0 * y2 - a1 * z1 - a2 * z2
                y2 = y1
                y1 = y
                z2 = z1
                z1 = z
                sumFull += x * x
                sumLow += z * z
            }
            full[f] = sumFull / FINE
            low[f] = sumLow / FINE
        }
    }

    private fun onsetEnvelope(
        full: DoubleArray,
        low: DoubleArray,
    ): DoubleArray {
        val n = full.size
        val rises = DoubleArray(n)
        for (i in 1 until n) {
            rises[i] = max(0.0, ln1p(1000 * low[i]) - ln1p(1000 * low[i - 1])) +
                0.5 * max(0.0, ln1p(1000 * full[i]) - ln1p(1000 * full[i - 1]))
        }
        // Minus the trailing 0.4 s mean, so a loud stretch does not read as a stream of onsets.
        val window = (FPS * 0.4).toInt()
        val onset = DoubleArray(n)
        var sum = 0.0
        for (i in 0 until n) {
            sum += rises[i]
            if (i >= window) sum -= rises[i - window]
            onset[i] = max(0.0, rises[i] - sum / min(i + 1, window))
        }
        val rms = sqrt(onset.sumOf { it * it } / n).takeIf { it > 0.0 } ?: 1.0
        for (i in 0 until n) onset[i] /= rms
        return onset
    }

    /** The best mean onset strength on a beat grid of [bpm], over every phase of that grid. */
    private fun combScore(
        onset: DoubleArray,
        bpm: Double,
        start: Int,
        end: Int,
    ): Double {
        val period = 60 * FPS / bpm
        var best = 0.0
        for (phase in 0 until period.toInt()) {
            var sum = 0.0
            var count = 0
            var t = start + phase.toDouble()
            while (t < end - 2) {
                val i = t.roundToInt()
                sum += max(onset[i - 1], max(onset[i], onset[i + 1]))
                count++
                t += period
            }
            if (count > 0) best = max(best, sum / count)
        }
        return best
    }

    /** Tempo in BPM and the beat period in frames: a 0.5 BPM sweep, then a 0.05 BPM refinement. */
    private fun combTempo(
        onset: DoubleArray,
        first: Int,
        last: Int,
    ): Pair<Double, Double> {
        val start = max(first, 1)
        var top = MIN_BPM
        var topScore = -1.0
        for (step in 0..((MAX_BPM - MIN_BPM) * 2).toInt()) {
            val bpm = MIN_BPM + step * 0.5
            val score = combScore(onset, bpm, start, last)
            if (score > topScore) {
                topScore = score
                top = bpm
            }
        }
        var bpm = top
        var bestScore = -1.0
        for (step in -12..12) {
            val candidate = top + step * 0.05
            val score = combScore(onset, candidate, start, last)
            if (score > bestScore) {
                bestScore = score
                bpm = candidate
            }
        }
        while (bpm < 100) bpm *= 2
        return bpm to 60 * FPS / bpm
    }

    /** Ellis (2007): every frame's best path of beats about one [period] apart, traced back from the end. */
    private fun beatTrack(
        onset: DoubleArray,
        period: Double,
    ): IntArray {
        val n = onset.size
        val shortest = (period / 2).roundToInt()
        val longest = (period * 2).roundToInt()
        val penalty = DoubleArray(longest + 1) { gap -> if (gap == 0) 0.0 else TIGHTNESS * ln(gap / period).pow(2) }
        val score = DoubleArray(n)
        val back = IntArray(n) { -1 }
        for (t in 0 until n) {
            var best = 0.0
            var arg = -1
            for (p in max(0, t - longest)..(t - shortest)) {
                val value = score[p] - penalty[t - p]
                if (arg < 0 || value > best) {
                    best = value
                    arg = p
                }
            }
            score[t] = onset[t] + if (arg >= 0) best else 0.0
            back[t] = arg
        }
        var t = (max(0, n - period.toInt()) until n).maxByOrNull { score[it] } ?: return IntArray(0)
        val beats = ArrayList<Int>()
        while (t >= 0) {
            beats.add(t)
            t = back[t]
        }
        beats.reverse()
        return beats.toIntArray()
    }

    /**
     * The beat that starts each bar. Of the four phases, the one where the bass hits hardest, with
     * half a vote for where the loudness changes between bars: sections start on a bar's first beat,
     * which is what tells beat 1 from beat 3.
     */
    private fun downbeats(
        beats: IntArray,
        full: DoubleArray,
        low: DoubleArray,
    ): IntArray {
        val n = full.size
        val bassHits = DoubleArray(n)
        for (i in 1 until n) bassHits[i] = max(0.0, ln1p(1000 * low[i]) - ln1p(1000 * low[i - 1]))

        fun strength(beat: Int): Double {
            var strongest = 0.0
            for (i in max(0, beat - 3)..min(n - 1, beat + 3)) strongest = max(strongest, bassHits[i])
            return strongest
        }

        fun barDb(startBeat: Int): Double {
            val a = beats[startBeat]
            val b = beats[min(startBeat + 4, beats.size - 1)]
            if (b <= a) return -90.0
            var sum = 0.0
            for (i in a until b) sum += full[i]
            return toDb(sum / (b - a))
        }

        val hitScores =
            DoubleArray(4) { phase ->
                var sum = 0.0
                var k = phase
                while (k < beats.size) {
                    sum += strength(beats[k])
                    k += 4
                }
                sum
            }
        val jumpScores =
            DoubleArray(4) { phase ->
                var sum = 0.0
                var previous = Double.NaN
                var k = phase
                while (k < beats.size - 4) {
                    val level = barDb(k)
                    if (!previous.isNaN()) sum += abs(level - previous)
                    previous = level
                    k += 4
                }
                sum
            }
        val maxHits = hitScores.max().takeIf { it > 0 } ?: 1.0
        val maxJumps = jumpScores.max().takeIf { it > 0 } ?: 1.0
        val phase = (0 until 4).maxBy { hitScores[it] / maxHits + 0.5 * jumpScores[it] / maxJumps }
        return IntArray((beats.size - phase + 3) / 4) { beats[phase + it * 4] }
    }

    /** Loudness of each bar, in dB: one value per pair of neighbouring [barLines]. */
    private fun barLevels(
        barLines: IntArray,
        full: DoubleArray,
    ): DoubleArray =
        DoubleArray(barLines.size - 1) { i ->
            val a = barLines[i]
            val b = min(barLines[i + 1], full.size)
            if (b <= a) return@DoubleArray -90.0
            var sum = 0.0
            for (j in a until b) sum += full[j]
            toDb(sum / (b - a))
        }

    /**
     * The last bar played within 10 dB of the median bar. Nonstop ends its last 8-bar phrase on bar
     * 151 at -7 dB and is at -33 dB a bar later, its tail running two more seconds; counting phrases
     * from section changes instead landed two bars off, because its 2-bar breaks blur four-bar means.
     */
    private fun musicEndBar(levels: DoubleArray): Int {
        val median = levels.sorted()[levels.size / 2]
        return levels.indexOfLast { it >= median - MUSIC_END_DB }.coerceAtLeast(0)
    }

    /**
     * The intro's end and the last chorus's start and end, as bar indices, labelled by loudness alone.
     * Parts are the stretches between section changes up to the music's end; a chorus is a part within
     * [CHORUS_DB] of the loudest; the intro is a first part, not a chorus, at least [SECTION_DB]
     * quieter than both parts after it. The last chorus is the last run of chorus parts in a row (a
     * drop that grows a layer half way is still one drop), and has an end only when a part follows it.
     * Null wherever loudness does not tell the parts apart: AutoMix then plays the next track from 0
     * and ends the outgoing one at its music end.
     */
    private fun partEdges(
        changeBars: List<Int>,
        levels: DoubleArray,
        endBar: Int,
    ): Triple<Int?, Int?, Int?> {
        val edges = (listOf(0) + changeBars.filter { it in 1..endBar } + (endBar + 1)).distinct()
        if (edges.size < 3) return Triple(null, null, null)
        val partLevels = (0 until edges.size - 1).map { i -> (edges[i] until edges[i + 1]).map { levels[it] }.average() }
        val loudest = partLevels.max()
        val isChorus = partLevels.map { it >= loudest - CHORUS_DB }
        val introEnd = edges[1].takeIf { !isChorus[0] && partLevels[0] <= partLevels.drop(1).take(2).min() - SECTION_DB }
        val lastChorus = isChorus.lastIndexOf(true)
        var runStart = lastChorus
        while (runStart > 0 && isChorus[runStart - 1]) runStart--
        val lastChorusEnd = edges[lastChorus + 1].takeIf { lastChorus < partLevels.size - 1 }
        // A run from the very first part means loudness never set a quieter part before it apart.
        return Triple(introEnd, edges[runStart].takeIf { runStart > 0 }, lastChorusEnd)
    }

    /** Section changes with the bar each starts on. */
    private fun sections(
        barLines: IntArray,
        levels: DoubleArray,
    ): List<Pair<Int, SectionChange>> {
        val found = ArrayList<Pair<Int, SectionChange>>()
        for (bar in SECTION_BARS..levels.size - SECTION_BARS) {
            var before = 0.0
            var after = 0.0
            for (j in bar - SECTION_BARS until bar) before += levels[j]
            for (j in bar until bar + SECTION_BARS) after += levels[j]
            val delta = (after - before) / SECTION_BARS
            if (abs(delta) <= SECTION_DB) continue
            val change = SectionChange(toMs(barLines[bar]), (delta * 10).roundToInt() / 10.0)
            val previous = found.lastOrNull()
            // One change per neighbourhood of four bars: the strongest.
            if (previous != null && bar - previous.first < SECTION_BARS) {
                if (abs(delta) > abs(previous.second.deltaDb)) found[found.lastIndex] = bar to change
            } else {
                found.add(bar to change)
            }
        }
        return found
    }
}
