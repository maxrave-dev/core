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
import kotlin.math.ln
import kotlin.math.pow
import kotlin.math.tanh

/**
 * How much of the opposite channel each ear gets, as bs2b's own three presets: Jan Meier's
 * (650 Hz, 9.5 dB), Chu Moy's (700 Hz, 6 dB) and its default (700 Hz, 4.5 dB).
 *
 * @param cutoffHz where the crossed signal is cut off: a head lets lows around and stops highs.
 * @param levelDb how far the crossed signal sits below the direct one at low frequencies.
 */
enum class CrossfeedLevel(
    val cutoffHz: Int,
    val levelDb: Double,
) {
    LIGHT(650, 9.5),
    MEDIUM(700, 6.0),
    STRONG(700, 4.5),
    ;

    companion object {
        fun fromStored(value: String): CrossfeedLevel = entries.firstOrNull { it.name == value } ?: MEDIUM
    }
}

/**
 * Night mode as ffmpeg `acompressor` arguments, with peak detection and [ATTACK_MS] short enough to be
 * instant. [makeupDb] stays below `-threshold * (1 - 1 / ratio)`, the most the compressor takes off a
 * full-scale peak, so nothing that came in below full scale leaves above it.
 */
enum class NightLevel(
    val thresholdDb: Double,
    val ratio: Double,
    val makeupDb: Double,
) {
    LIGHT(-20.0, 1.5, 4.4),
    MEDIUM(-26.0, 2.0, 9.4),
    STRONG(-32.0, 3.0, 16.3),
    ;

    companion object {
        /** `acompressor`'s shortest attack: its coefficient reaches 1 at every rate up to 400 kHz. */
        const val ATTACK_MS = 0.01
        const val RELEASE_MS = 400.0

        /** `acompressor`'s own default, spelled out so that both renderings quote one number. */
        const val KNEE = 2.82843

        fun fromStored(value: String): NightLevel = entries.firstOrNull { it.name == value } ?: MEDIUM
    }
}

enum class ModulationType {
    CHORUS,
    FLANGER,
    ;

    companion object {
        fun fromStored(value: String): ModulationType = entries.firstOrNull { it.name == value } ?: CHORUS
    }
}

/** Chorus or flanger: one swept delay, long and without feedback for the first, short with it for the second. */
data class ModulationEffect(
    val type: ModulationType,
    val speedHz: Float,
    /** `0..1` */
    val depth: Float,
    /** `0..1` */
    val mix: Float,
) {
    /**
     * The `flanger` filter's arguments; out-of-range and NaN settings land inside what it accepts. Worked out
     * here and not when asked, because an audio thread asks and must not allocate.
     */
    val flanger: FlangerSettings = settingsOf(type, clamp(speedHz, MIN_SPEED_HZ, MAX_SPEED_HZ), clamp(depth, 0f, 1f), clamp(mix, 0f, 1f) * 100.0)

    companion object {
        const val MIN_SPEED_HZ = 0.1f
        const val MAX_SPEED_HZ = 5f

        private fun settingsOf(
            type: ModulationType,
            speed: Double,
            amount: Double,
            width: Double,
        ): FlangerSettings =
            when (type) {
                ModulationType.CHORUS -> FlangerSettings(18.0, 0.5 + 6.0 * amount, 0.0, width, speed, 50.0)
                ModulationType.FLANGER -> FlangerSettings(1.0, 0.5 + 4.5 * amount, 40.0, width, speed, 25.0)
            }

        private fun clamp(
            value: Float,
            min: Float,
            max: Float,
        ): Double = (if (value.isNaN()) min else value.coerceIn(min, max)).toDouble()
    }
}

/** ffmpeg `flanger`'s options, in its own units: milliseconds, percent and Hz. */
data class FlangerSettings(
    val delayMs: Double,
    val depthMs: Double,
    val regenPercent: Double,
    val widthPercent: Double,
    val speedHz: Double,
    val phasePercent: Double,
)

/**
 * What each ear finally gets.
 *
 * @param mono both ears hear the average of the two channels.
 * @param balance -1 only left .. 1 only right. Only ever turns the other side down.
 */
data class OutputMix(
    val mono: Boolean,
    val balance: Float,
) {
    private val side: Double get() = if (balance.isNaN()) 0.0 else balance.coerceIn(-1f, 1f).toDouble()
    val leftGain: Double get() = minOf(1.0, 1.0 - side)
    val rightGain: Double get() = minOf(1.0, 1.0 + side)

    /** True when this changes nothing: stereo, and centred. */
    val isNeutral: Boolean get() = !mono && side == 0.0
}

/** Overdrive: `tanh(drive * x) * level`, levelled so that a sample at 0.35 of full scale keeps its size. */
object Distortion {
    /** Below this the effect is off: there is nothing to hear, and [level] heads for infinity. */
    const val MIN_AMOUNT = 0.01f

    fun drive(amount: Float): Double = 12.0 * (if (amount.isNaN()) MIN_AMOUNT else amount.coerceIn(MIN_AMOUNT, 1f))

    fun level(drive: Double): Double = 0.35 / tanh(0.35 * drive)
}

/** Linear up to 0.9 of full scale, then bends smoothly towards it: nothing leaves above 1. */
fun softLimit(x: Double): Double {
    val magnitude = abs(x)
    if (magnitude <= 0.9) return x
    val bent = 0.9 + 0.1 * tanh((magnitude - 0.9) / 0.1)
    return if (x < 0) -bent else bent
}

/**
 * Bauer stereophonic-to-binaural crossfeed (bs2b): a one-pole low-pass of the opposite channel added to a
 * one-pole high-boost of the ear's own, scaled back to unity at DC. The kernel and MpvEffectGraphs' aeval
 * expression both build their filters from these numbers.
 */
object Crossfeed {
    private fun lowDb(level: CrossfeedLevel) = level.levelDb * -5.0 / 6.0 - 3.0

    /** Gain of the crossed signal at DC. */
    fun crossedGain(level: CrossfeedLevel): Double = 10.0.pow(lowDb(level) / 20.0)

    /** How much of the direct signal's lows the high-boost takes away. */
    fun boostGain(level: CrossfeedLevel): Double = 1 - 10.0.pow((level.levelDb / 6.0 - 3.0) / 20.0)

    /** The high-boost's corner, placed so that the two filters add up flat for a centred signal. */
    fun highCutoffHz(level: CrossfeedLevel): Double =
        level.cutoffHz * 2.0.pow((lowDb(level) - 20.0 * ln(boostGain(level)) / ln(10.0)) / 12.0)

    fun outputGain(level: CrossfeedLevel): Double = 1 / (1 - boostGain(level) + crossedGain(level))
}
