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

import kotlin.math.abs
import kotlin.math.roundToLong

/**
 * Where an AutoMix fade happens, in each track's own milliseconds: the outgoing track's window and
 * the second the incoming track plays from.
 */
data class TransitionPlan(
    /** The outgoing track's position when the blend starts. */
    val outgoingStartMs: Long,
    /**
     * The outgoing track's position when the blend ends: its music's end, later only to spare the first
     * half of its last drop, even past its last sound (the track then ends under the fade).
     */
    val outgoingEndMs: Long,
    /** The fade's length: the adapters' own formula, shortened only by a late start. */
    val durationMs: Long,
    /** Where the incoming track starts playing. */
    val incomingStartMs: Long,
    /** Null when the two are not mixed on the beat: too far apart in tempo, or one of them keeps no even beat. */
    val beatMatch: BeatMatch? = null,
) {
    /**
     * The same plan for a blend that starts with the outgoing track already [outgoingPositionMs] in:
     * a late start keeps the drop on the phrase end by starting the incoming track that much later
     * and shortening the blend. Null when that leaves under a second, or when the position is not
     * near the window at all (a seek, the end-of-file path); the caller then fades the old way.
     */
    fun startingAt(outgoingPositionMs: Long): TransitionPlan? {
        if (outgoingPositionMs < outgoingStartMs - TOLERANCE_MS) return null
        val late = (outgoingPositionMs - outgoingStartMs).coerceAtLeast(0)
        // On the beat the outgoing track is played at the mean of the two tempi.
        val lost = if (beatMatch != null) (late / ((1 + beatMatch.ratio) / 2)).roundToLong() else late
        if (durationMs - lost < MIN_DURATION_MS) return null
        val start = outgoingStartMs + late
        val incoming = beatMatch?.incomingAt(start.toDouble())?.roundToLong() ?: (incomingStartMs + late)
        return copy(outgoingStartMs = start, durationMs = durationMs - lost, incomingStartMs = incoming)
    }

    private companion object {
        const val TOLERANCE_MS = 1_000L
        const val MIN_DURATION_MS = 1_000L
    }
}

/**
 * Decides only WHERE an AutoMix fade sits, from the parts the waveform's loudness tells apart: the
 * second the outgoing track starts and ends it, and the second the incoming track plays from. How long it lasts (the adapters' tempo/key
 * formula) and what it does (filters, volume, tempo and pitch ramp) stay exactly as they were.
 */
object TransitionPlanner {
    // Mirrors BPM_RAMP_PORTION in both adapters: the outgoing tempo reaches its target within this
    // share of the blend on a smoothstep, then holds.
    private const val RAMP_PORTION = 0.6

    // A tenth is where most people begin to mind a changed tempo (Ishizaki et al., ISMIR 2009, 4.2).
    private const val MOST_STRETCH = 1.1001

    // Between a measured tempo and one that was looked up.
    private const val SAME_TEMPO = 0.02

    /**
     * The outgoing song is mixed out over its outro, as DJs do: the fade ends where its music ends. It
     * never starts before the second half of the last drop (after the rest that splits it, or its
     * middle when no rest was found), so the first half is always heard to its end; when the outro is
     * too short to hold the fade, the fade starts there and keeps its length, the outgoing track ending
     * under it (both adapters ignore its end of file while fading). Starting earlier so the fade ends on
     * the last sound put it a second into the drop on songs that end on their drop. The incoming
     * track plays from where the end of its intro lands on the fade's end; from 0 when its intro is
     * shorter than the fade, or not told apart.
     *
     * Two tracks that keep an even beat close enough to each other are mixed on it, see [BeatMatch]: both then start on
     * the bar line closest by, or on the next one where that would cut into the drop or lie before the track, and
     * [outgoingSpeedRatio] is not used.
     *
     * @param durationMs the length the adapters' tempo/key formula gives this pair, used as is.
     * @param outgoingSpeedRatio the speed the outgoing track ramps to over the fade (1.0 = none).
     * @param outgoingBpm what the tempo was looked up to be, if it was: a grid that says otherwise is not trusted.
     * @return null when the outgoing song is too short to hold the fade.
     */
    fun plan(
        outgoing: TrackStructure,
        incoming: TrackStructure,
        durationMs: Long,
        outgoingSpeedRatio: Float,
        outgoingBpm: Int? = null,
        incomingBpm: Int? = null,
    ): TransitionPlan? {
        val from = outgoing.grid?.takeIf { it.agreesWith(outgoingBpm) }
        val to = incoming.grid?.takeIf { it.agreesWith(incomingBpm) }
        val ratio = if (from != null && to != null) folded(from.beatMs / to.beatMs) else 0.0
        // The same from the slower to the faster and back.
        val isMatched = ratio > 0 && maxOf(ratio, 1 / ratio) <= MOST_STRETCH
        // The outgoing track covers more (or less) of its own timeline than the fade lasts, because
        // its speed ramps: smoothstep over RAMP_PORTION averages half way, then holds the target.
        val outgoingAdvance =
            if (isMatched) {
                (durationMs * (1 + ratio) / 2).toLong()
            } else {
                (durationMs * (1 + (outgoingSpeedRatio - 1) * (1 - RAMP_PORTION / 2))).toLong()
            }
        val secondHalf =
            outgoing.lastDropSecondHalfMs
                ?: outgoing.lastChorusStartMs?.let { dropStart ->
                    dropStart + ((outgoing.lastChorusEndMs ?: outgoing.musicEndMs) - dropStart) / 2
                }
        val start = maxOf(outgoing.musicEndMs - outgoingAdvance, secondHalf ?: Long.MIN_VALUE)
        if (start <= outgoing.firstSoundMs) return null
        if (isMatched && from != null && to != null) {
            var bar = from.barNear(start.toDouble())
            // The first half of the drop is heard to its end here too.
            if (secondHalf != null && bar < secondHalf - from.beatMs / 2) bar += from.beatMs * 4
            // Over the fade the incoming track covers what the outgoing one does, at its own tempo.
            var entry = to.barNear(incoming.introEndMs?.let { (it - outgoingAdvance / ratio).coerceAtLeast(0.0) } ?: 0.0)
            if (entry < 0) entry += to.beatMs * 4
            return TransitionPlan(
                outgoingStartMs = bar.roundToLong(),
                outgoingEndMs = bar.roundToLong() + outgoingAdvance,
                durationMs = durationMs,
                incomingStartMs = entry.roundToLong(),
                // Where one has two beats to the other's one, half a beat of the slower one is a beat of the pair.
                beatMatch = BeatMatch(ratio, bar, entry, minOf(to.beatMs, from.beatMs / ratio)),
            )
        }
        return TransitionPlan(
            outgoingStartMs = start,
            outgoingEndMs = start + outgoingAdvance,
            durationMs = durationMs,
            incomingStartMs = incoming.introEndMs?.let { (it - durationMs).coerceAtLeast(0) } ?: 0L,
        )
    }

    private fun BeatGrid.agreesWith(bpm: Int?): Boolean = bpm == null || bpm <= 0 || abs(folded(bpm * beatMs / 60_000) - 1) <= SAME_TEMPO

    /** Twice as fast is the same beat. */
    private fun folded(ratio: Double): Double =
        when {
            ratio > 1.5 -> ratio / 2
            ratio < 0.67 -> ratio * 2
            else -> ratio
        }
}
