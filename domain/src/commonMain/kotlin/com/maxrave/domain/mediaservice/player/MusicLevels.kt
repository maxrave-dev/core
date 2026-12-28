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

package com.maxrave.domain.mediaservice.player

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/** From the bass up to the hiss: what the bars beside the song playing follow. */
const val MUSIC_BANDS = 5

/** [MusicLevels] keeps one level a band per 1 / [MUSIC_LEVELS_PER_SECOND] s of a track. */
const val MUSIC_LEVELS_PER_SECOND = 40

/**
 * How loud each of a track's [MUSIC_BANDS] bands is over time, measured from its own decoded audio. Each is told
 * against its own loudest moment nearby, so a quiet verse moves the bars as much as a loud chorus does.
 *
 * Not thread-safe, as [BassEnvelope] is not.
 */
class MusicLevels {
    /** Band by band, slot after slot; below 0 where nothing was heard. */
    private var levels = FloatArray(0)
    private val loudest = FloatArray(MUSIC_BANDS)

    private var sampleRate = 0
    private var bands = emptyList<BandPass>()
    private var slot = -1
    private var count = 0
    private val sums = DoubleArray(MUSIC_BANDS)

    /** One mono sample, -1..1, heard at [timeUs] into the track. */
    fun add(
        timeUs: Long,
        sample: Float,
        sampleRate: Int,
    ) {
        if (timeUs < 0L || sampleRate <= 0) return
        if (sampleRate != this.sampleRate) {
            this.sampleRate = sampleRate
            bands = CENTRES_HZ.map { BandPass(it, sampleRate) }
        }
        val current = (timeUs * MUSIC_LEVELS_PER_SECOND / 1_000_000L).toInt()
        if (current != slot) {
            closeSlot()
            slot = current
        }
        for (band in 0 until MUSIC_BANDS) {
            val passed = bands[band].pass(sample.toDouble())
            sums[band] += passed * passed
        }
        count++
    }

    /** Each band from 0 (still) to 1 (as loud as it gets nearby) at [positionMs]; null where nothing was heard. */
    fun at(positionMs: Long): FloatArray? {
        if (positionMs < 0L) return null
        val index = (positionMs * MUSIC_LEVELS_PER_SECOND / 1000L).toInt()
        if (index >= levels.size / MUSIC_BANDS || levels[index * MUSIC_BANDS] < 0f) return null
        val last = levels.size / MUSIC_BANDS - 1
        return FloatArray(MUSIC_BANDS) { band ->
            var nearby = loudest[band] * QUIET_SHARE
            for (near in maxOf(0, index - WINDOW)..minOf(last, index + WINDOW)) {
                nearby = maxOf(nearby, levels[near * MUSIC_BANDS + band])
            }
            if (nearby <= 0f) 0f else ((levels[index * MUSIC_BANDS + band] / nearby - FLOOR) / (1f - FLOOR)).coerceIn(0f, 1f)
        }
    }

    /** One byte a band and slot, for keeping; [fromBytes] tells the same again. */
    fun toBytes(): ByteArray {
        closeSlot()
        return ByteArray(levels.indexOfLast { it >= 0f } + 1) { index ->
            val peak = loudest[index % MUSIC_BANDS].takeIf { it > 0f } ?: 1f
            (levels[index].coerceAtLeast(0f) / peak * 255f).toInt().coerceIn(0, 255).toByte()
        }
    }

    private fun closeSlot() {
        if (count > 0 && slot in 0 until MAX_SLOTS) {
            if ((slot + 1) * MUSIC_BANDS > levels.size) {
                val before = levels
                // Twice as long each time: Android measures where the sound is played, and copies there.
                val slots = maxOf(slot + 1, before.size / MUSIC_BANDS * 2, FIRST_SLOTS).coerceAtMost(MAX_SLOTS)
                levels = FloatArray(slots * MUSIC_BANDS) { before.getOrElse(it) { -1f } }
            }
            for (band in 0 until MUSIC_BANDS) {
                val level = sqrt(sums[band] / count).toFloat()
                levels[slot * MUSIC_BANDS + band] = level
                loudest[band] = maxOf(loudest[band], level)
            }
        }
        sums.fill(0.0)
        count = 0
    }

    /**
     * Two of the Audio EQ Cookbook's band-pass filters in a row. A gentler split lets the bars go up and down
     * together: over two songs their heights correlated by 0.5, and by 0.2 with this.
     */
    private class BandPass(
        centreHz: Double,
        sampleRate: Int,
    ) {
        private val turn = 2.0 * PI * centreHz / sampleRate
        private val alpha = sin(turn) / (2.0 * QUALITY)
        private val gain = alpha / (1.0 + alpha)
        private val a1 = -2.0 * cos(turn) / (1.0 + alpha)
        private val a2 = (1.0 - alpha) / (1.0 + alpha)
        private val memory = DoubleArray(4)

        fun pass(sample: Double): Double = stage(stage(sample, 0), 2)

        private fun stage(
            sample: Double,
            at: Int,
        ): Double {
            val passed = gain * sample + memory[at]
            memory[at] = memory[at + 1] - a1 * passed
            memory[at + 1] = -gain * sample - a2 * passed
            return passed
        }
    }

    companion object {
        /** Kick, bass line, voices, what makes them bright, and snares. Desktop and iOS measure at 8 kHz: nothing over 4 kHz. */
        private val CENTRES_HZ = listOf(65.0, 210.0, 560.0, 1_300.0, 2_800.0)
        private const val QUALITY = 1.1

        // Two seconds either side, and never against less than this share of the loudest of the track.
        private const val WINDOW = 2 * MUSIC_LEVELS_PER_SECOND
        private const val QUIET_SHARE = 0.15f

        /** Music hardly ever falls silent between two beats: below this share of the loudest a bar rests. */
        private const val FLOOR = 0.2f
        private const val FIRST_SLOTS = 60 * MUSIC_LEVELS_PER_SECOND
        private const val MAX_SLOTS = 6 * 3600 * MUSIC_LEVELS_PER_SECOND

        fun fromBytes(kept: ByteArray): MusicLevels =
            MusicLevels().apply {
                levels = FloatArray(kept.size) { (kept[it].toInt() and 0xFF) / 255f }
                loudest.fill(1f)
            }
    }
}
