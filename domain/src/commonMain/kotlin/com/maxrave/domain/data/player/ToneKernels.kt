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

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tanh

// The arithmetic behind crossfeed, night mode, chorus/flanger, distortion and mono/balance, run by
// Android's and iOS's audio threads. Desktop renders the same numbers into mpv's filters, so each one
// follows ffmpeg's filter to the sample. Nothing here allocates outside `configure`.

/** Which effects a [StereoEffectKernel] runs: they sit at three different places in the chain. */
enum class EffectStage {
    /** Chorus/flanger, then distortion: after the equalizer, ahead of the echo and the reverb. */
    COLOUR,

    /** Crossfeed, then night mode: after the echo and the reverb. */
    HEADPHONE,

    /** Mono and balance: the very last thing, after 8D. */
    OUTPUT,
}

/**
 * One stage of effects over a stereo signal, a frame at a time: [process] takes a frame and leaves the
 * result in [left] and [right]. A one-channel track passes the same sample twice and reads [left].
 *
 * Audio thread only. [sync] goes by identity, like every other effect: a caller hands over a fresh
 * [AudioEffects] on each change and never mutates one.
 */
class StereoEffectKernel(
    private val stage: EffectStage,
) {
    private var sampleRate = 0
    private var channelCount = 0
    private var applied: AudioEffects? = null

    private val modulation = FlangerKernel()
    private val crossfeed = CrossfeedKernel()
    private val night = NightKernel()
    private var appliedModulation: ModulationEffect? = null
    private var appliedDistortion: Float? = null
    private var drive = 0.0
    private var driveLevel = 0.0
    private var crossfeedOn = false
    private var nightOn = false
    private var mono = false
    private var leftGain = 1.0
    private var rightGain = 1.0

    /** True while this stage has nothing switched on. */
    var isBypassed = true
        private set

    var left = 0.0
        private set
    var right = 0.0
        private set

    /** @return true when the format changed, and every history with it. */
    fun configure(
        sampleRate: Int,
        channelCount: Int,
    ): Boolean {
        if (sampleRate == this.sampleRate && channelCount == this.channelCount) return false
        this.sampleRate = sampleRate
        this.channelCount = channelCount
        if (stage == EffectStage.COLOUR) modulation.configure(sampleRate)
        flush()
        applied = null
        appliedModulation = null
        return true
    }

    /** A jump in the audio: what came before must not be heard in what comes next. */
    fun flush() {
        modulation.flush()
        crossfeed.flush()
        night.flush()
    }

    fun sync(effects: AudioEffects) {
        if (effects === applied) return
        applied = effects
        when (stage) {
            EffectStage.COLOUR -> {
                // Compared by value: dragging another effect's slider hands over a new object too.
                val swept = effects.modulation
                if (swept != appliedModulation) {
                    // Switched off, an effect forgets what it heard, so it cannot replay it later.
                    if (swept == null) modulation.flush() else modulation.set(swept.flanger)
                    appliedModulation = swept
                }
                val amount = effects.distortion
                if (amount != null && amount != appliedDistortion) {
                    drive = Distortion.drive(amount)
                    driveLevel = Distortion.level(drive)
                }
                appliedDistortion = amount
                isBypassed = swept == null && amount == null
            }

            EffectStage.HEADPHONE -> {
                // One channel has no opposite side to take anything from.
                val level = effects.crossfeed.takeIf { channelCount == 2 }
                if (level == null && crossfeedOn) crossfeed.flush()
                level?.let { crossfeed.set(it, sampleRate) }
                crossfeedOn = level != null
                val quiet = effects.night
                if (quiet == null && nightOn) night.flush()
                quiet?.let { night.set(it, sampleRate) }
                nightOn = quiet != null
                isBypassed = !crossfeedOn && !nightOn
            }

            EffectStage.OUTPUT -> {
                val mix = effects.output?.takeUnless { it.isNeutral }
                mono = mix?.mono == true
                leftGain = mix?.leftGain ?: 1.0
                rightGain = mix?.rightGain ?: 1.0
                isBypassed = mix == null
            }
        }
    }

    fun process(
        inputLeft: Double,
        inputRight: Double,
    ) {
        var l = inputLeft
        var r = inputRight
        when (stage) {
            EffectStage.COLOUR -> {
                if (appliedModulation != null) {
                    modulation.process(l, r)
                    l = modulation.left
                    r = modulation.right
                }
                if (appliedDistortion != null) {
                    l = tanh(drive * l) * driveLevel
                    r = tanh(drive * r) * driveLevel
                }
            }

            EffectStage.HEADPHONE -> {
                if (crossfeedOn) {
                    crossfeed.process(l, r)
                    l = crossfeed.left
                    r = crossfeed.right
                }
                if (nightOn) {
                    val gain = night.gain(l, r)
                    l *= gain
                    r *= gain
                }
            }

            EffectStage.OUTPUT -> {
                if (mono) {
                    l = (l + r) / 2
                    r = l
                }
                l *= leftGain
                r *= rightGain
            }
        }
        left = l
        right = r
    }
}

/** ffmpeg's `flanger` (af_flanger.c) with sine sweep and linear interpolation, over two channels. */
private class FlangerKernel {
    private var sampleRate = 0

    // One length for every setting: the filter sizes its ring to the sweep it was given, but reads the
    // same samples out of a longer one. Doubles, as the filter runs in.
    private var ringLeft = DoubleArray(0)
    private var ringRight = DoubleArray(0)
    private var position = 0
    private var lastLeft = 0.0
    private var lastRight = 0.0

    /** Frames in one sweep, and how far into it the left channel is. */
    private var sweepLength = 1
    private var sweepPosition = 0
    private var sweepStart = 0
    private var rightOffset = 0

    private var minDelay = 0.0
    private var maxDelay = 0.0
    private var feedback = 0.0
    private var dryGain = 1.0
    private var wetGain = 0.0

    var left = 0.0
        private set
    var right = 0.0
        private set

    fun configure(sampleRate: Int) {
        this.sampleRate = sampleRate
        val length = (sampleRate * RING_SECONDS).toInt() + 4
        ringLeft = DoubleArray(length)
        ringRight = DoubleArray(length)
        flush()
    }

    fun flush() {
        ringLeft.fill(0.0)
        ringRight.fill(0.0)
        position = 0
        lastLeft = 0.0
        lastRight = 0.0
        sweepPosition = 0
    }

    fun set(settings: FlangerSettings) {
        val length = (sampleRate / settings.speedHz).toInt().coerceAtLeast(1)
        // Dragging Speed keeps the sweep where it is instead of starting it over.
        if (length != sweepLength) sweepPosition = (sweepPosition.toDouble() / sweepLength * length).toInt() % length
        sweepLength = length
        // The sweep starts at the bottom of the sine, 3π/2 into the filter's table.
        sweepStart = (0.75 * length + 0.5).toInt()
        rightOffset = (length * (settings.phasePercent / 100) + 0.5).toInt()
        val samples = ((settings.delayMs + settings.depthMs) / 1000 * sampleRate + 2.5).toInt()
        minDelay = (settings.delayMs / 1000 * sampleRate).roundToInt().toDouble()
        maxDelay = samples - 2.0
        feedback = settings.regenPercent / 100
        val width = settings.widthPercent / 100
        dryGain = 1 / (1 + width)
        wetGain = width / (1 + width) * (1 - abs(feedback))
    }

    fun process(
        inputLeft: Double,
        inputRight: Double,
    ) {
        position = if (position == 0) ringLeft.size - 1 else position - 1
        lastLeft = read(ringLeft, inputLeft + lastLeft * feedback, delayAt(0))
        lastRight = read(ringRight, inputRight + lastRight * feedback, delayAt(rightOffset))
        left = inputLeft * dryGain + lastLeft * wetGain
        right = inputRight * dryGain + lastRight * wetGain
        sweepPosition++
        if (sweepPosition >= sweepLength) sweepPosition = 0
    }

    private fun delayAt(offset: Int): Double {
        val point = (sweepPosition + offset + sweepStart) % sweepLength
        return (sin(point.toDouble() / sweepLength * 2 * PI) + 1) / 2 * (maxDelay - minDelay) + minDelay
    }

    private fun read(
        ring: DoubleArray,
        written: Double,
        delay: Double,
    ): Double {
        ring[position] = written
        val whole = delay.toInt()
        var first = position + whole
        if (first >= ring.size) first -= ring.size
        var second = first + 1
        if (second == ring.size) second = 0
        return ring[first] + (ring[second] - ring[first]) * (delay - whole)
    }

    private companion object {
        /** Longer than the longest sweep reaches: 18 ms of chorus plus 6.5 ms of depth. */
        const val RING_SECONDS = 0.04
    }
}

private class CrossfeedKernel {
    private var appliedLevel: CrossfeedLevel? = null
    private var appliedRate = 0

    private var lowPole = 0.0
    private var lowGain = 0.0
    private var highPole = 0.0
    private var highGain = 1.0
    private var outputGain = 1.0

    private var lowLeft = 0.0
    private var lowRight = 0.0
    private var highLeft = 0.0
    private var highRight = 0.0
    private var previousLeft = 0.0
    private var previousRight = 0.0

    var left = 0.0
        private set
    var right = 0.0
        private set

    fun set(
        level: CrossfeedLevel,
        sampleRate: Int,
    ) {
        if (level == appliedLevel && sampleRate == appliedRate) return
        appliedLevel = level
        appliedRate = sampleRate
        val rate = sampleRate.coerceAtLeast(1)
        lowPole = exp(-2 * PI * level.cutoffHz / rate)
        highPole = exp(-2 * PI * Crossfeed.highCutoffHz(level) / rate)
        lowGain = Crossfeed.crossedGain(level) * (1 - lowPole)
        highGain = 1 - Crossfeed.boostGain(level) * (1 - highPole)
        outputGain = Crossfeed.outputGain(level)
    }

    fun flush() {
        lowLeft = 0.0
        lowRight = 0.0
        highLeft = 0.0
        highRight = 0.0
        previousLeft = 0.0
        previousRight = 0.0
    }

    fun process(
        inputLeft: Double,
        inputRight: Double,
    ) {
        lowLeft = lowGain * inputRight + lowPole * lowLeft
        lowRight = lowGain * inputLeft + lowPole * lowRight
        highLeft = highGain * inputLeft - highPole * previousLeft + highPole * highLeft
        highRight = highGain * inputRight - highPole * previousRight + highPole * highRight
        previousLeft = inputLeft
        previousRight = inputRight
        // The high-boost can overshoot, by 1.33 at worst, when both channels flip at full scale.
        left = softLimit((highLeft + lowLeft) * outputGain)
        right = softLimit((highRight + lowRight) * outputGain)
    }
}

/** ffmpeg's `acompressor` (af_sidechaincompress.c): downward, peak detection, loudest channel decides. */
private class NightKernel {
    private var appliedLevel: NightLevel? = null
    private var appliedRate = 0

    private var ratio = 1.0
    private var threshold = 0.0
    private var kneeStart = 0.0
    private var kneeStop = 0.0
    private var compressedKneeStop = 0.0
    private var linearKneeStart = 0.0
    private var makeup = 1.0
    private var attack = 1.0
    private var release = 1.0
    private var envelope = 0.0

    fun set(
        level: NightLevel,
        sampleRate: Int,
    ) {
        if (level == appliedLevel && sampleRate == appliedRate) return
        appliedLevel = level
        appliedRate = sampleRate
        val linearThreshold = 10.0.pow(level.thresholdDb / 20)
        ratio = level.ratio
        threshold = ln(linearThreshold)
        linearKneeStart = linearThreshold / sqrt(NightLevel.KNEE)
        kneeStart = ln(linearKneeStart)
        kneeStop = ln(linearThreshold * sqrt(NightLevel.KNEE))
        compressedKneeStop = (kneeStop - threshold) / ratio + threshold
        makeup = 10.0.pow(level.makeupDb / 20)
        val rate = sampleRate.coerceAtLeast(1)
        attack = minOf(1.0, 1 / (NightLevel.ATTACK_MS * rate / 4000))
        release = minOf(1.0, 1 / (NightLevel.RELEASE_MS * rate / 4000))
    }

    fun flush() {
        envelope = 0.0
    }

    /** Takes one frame and returns the gain both of its channels get. */
    fun gain(
        left: Double,
        right: Double,
    ): Double {
        val peak = maxOf(abs(left), abs(right))
        envelope += (peak - envelope) * (if (peak > envelope) attack else release)
        if (envelope <= linearKneeStart) return makeup
        val slope = ln(envelope)
        val compressed =
            if (slope < kneeStop) {
                knee(slope)
            } else {
                (slope - threshold) / ratio + threshold
            }
        return exp(compressed - slope) * makeup
    }

    /** Hermite curve from the untouched line into the compressed one (hermite.h). */
    private fun knee(x: Double): Double {
        val width = kneeStop - kneeStart
        val t = (x - kneeStart) / width
        val m0 = width
        val m1 = width / ratio
        val c2 = -3 * kneeStart - 2 * m0 + 3 * compressedKneeStop - m1
        val c3 = 2 * kneeStart + m0 - 2 * compressedKneeStop + m1
        return ((c3 * t + c2) * t + m0) * t + kneeStart
    }
}
