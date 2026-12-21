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

@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package com.maxrave.data.player

import com.maxrave.logger.Logger
import com.maxrave.data.player.dsp.BiquadFilter
import com.maxrave.data.player.dsp.EchoKernel
import com.maxrave.data.player.dsp.EightDKernel
import com.maxrave.data.player.dsp.PartitionedConvolver
import com.maxrave.data.player.dsp.Sonic
import com.maxrave.domain.data.player.AudioEffects
import com.maxrave.domain.data.player.EffectStage
import com.maxrave.domain.data.player.EightDOrbit
import com.maxrave.domain.data.player.ReverbImpulseResponse
import com.maxrave.domain.data.player.ReverbPreset
import com.maxrave.domain.data.player.StereoEffectKernel
import kotlinx.cinterop.CPointer
import kotlinx.cinterop.FloatVar
import kotlinx.cinterop.StableRef
import kotlinx.cinterop.alloc
import kotlinx.cinterop.asStableRef
import kotlinx.cinterop.get
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.pointed
import kotlinx.cinterop.ptr
import kotlinx.cinterop.reinterpret
import kotlinx.cinterop.set
import kotlinx.cinterop.staticCFunction
import kotlinx.cinterop.value
import platform.AVFoundation.AVAssetTrack
import platform.AVFoundation.AVMutableAudioMix
import platform.AVFoundation.AVMutableAudioMixInputParameters
import platform.AVFoundation.AVPlayerItem
import platform.AVFoundation.audioMix
import platform.CoreAudioTypes.AudioBuffer
import platform.CoreAudioTypes.AudioBufferList
import platform.CoreAudioTypes.AudioStreamBasicDescription
import platform.CoreAudioTypes.kAudioFormatFlagIsFloat
import platform.CoreAudioTypes.kAudioFormatFlagIsNonInterleaved
import platform.CoreFoundation.CFRelease
import platform.CoreFoundation.kCFAllocatorDefault
import platform.CoreMedia.CMItemCount
import platform.CoreMedia.CMItemCountVar
import platform.MediaToolbox.MTAudioProcessingTapCallbacks
import platform.MediaToolbox.MTAudioProcessingTapCreate
import platform.MediaToolbox.MTAudioProcessingTapFlags
import platform.MediaToolbox.MTAudioProcessingTapFlagsVar
import platform.MediaToolbox.MTAudioProcessingTapGetSourceAudio
import platform.MediaToolbox.MTAudioProcessingTapGetStorage
import platform.MediaToolbox.MTAudioProcessingTapRef
import platform.MediaToolbox.MTAudioProcessingTapRefVar
import platform.MediaToolbox.kMTAudioProcessingTapCallbacksVersion_0
import platform.MediaToolbox.kMTAudioProcessingTapCreationFlag_PreEffects
import platform.MediaToolbox.kMTAudioProcessingTapFlag_StartOfStream
import kotlinx.cinterop.COpaquePointer
import kotlinx.cinterop.COpaquePointerVar
import kotlin.concurrent.Volatile
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.tanh
import kotlin.time.TimeSource

/** Ten ISO octave centres, the same bands Android's EqualizerAudioProcessor and mpv's `equalizer` run. */
private val EQ_BANDS_HZ = intArrayOf(31, 62, 125, 250, 500, 1_000, 2_000, 4_000, 8_000, 16_000)
private const val EQ_Q = 1.41

internal data class EqCurve(
    val bandsDb: List<Float>,
    val preampDb: Float,
) {
    val isFlat: Boolean = preampDb == 0f && bandsDb.all { it == 0f }

    companion object {
        val FLAT = EqCurve(emptyList(), 0f)
    }
}

/**
 * Settings every player shares, read by the audio thread by identity, as Android's processors read
 * their suppliers: a caller hands over a fresh object on every change and never mutates one.
 */
internal class IosAudioSettings {
    @Volatile var eq: EqCurve = EqCurve.FLAT

    @Volatile var effects: AudioEffects = AudioEffects.NONE

    /** Pitch as a ratio, 1 = unchanged: AVAudioUnitTimePitch for songs, the tap's shifter for video. */
    @Volatile var pitch: Float = 1f

    val orbit = EightDOrbit()
}

/**
 * One track's audio chain, in Android's order: equalizer, chorus/flanger and distortion, delay, reverb,
 * crossfeed and night mode, the crossfade's DJ filter, pitch (video only: songs shift theirs in
 * AVAudioUnitTimePitch), 8D, mono/balance, then the crossfade's volume and the normalisation gain. It
 * runs on the audio render thread, for an engine deck ([process] on [left] and [right]) or in AVPlayer's
 * audio tap ([processBufferList]), so nothing in it allocates once configured.
 */
internal class TrackAudioProcessor(
    private val settings: IosAudioSettings,
    private val shiftsPitch: Boolean,
) {
    /** Linear gain from the track's loudness; above 1 the output is soft-limited instead of clipped. */
    @Volatile var normalizeGain: Float = 1f

    @Volatile var djFilterEnabled: Boolean = false

    @Volatile var djCutoffHz: Float = 20_000f

    @Volatile var djFilterType: BiquadFilter.FilterType = BiquadFilter.FilterType.LOW_PASS

    private var sampleRate = 0
    private var channelCount = 0
    private var supported = false
    private var nonInterleaved = true

    /** The working buffers [process] runs on, [maxFrames] long. */
    var left = FloatArray(0)
        private set
    var right = FloatArray(0)
        private set
    val maxFrames: Int get() = left.size

    // Equalizer
    private var appliedEq: EqCurve? = null
    private val eqCoefficients = DoubleArray(EQ_BANDS_HZ.size * 5)
    private val eqState = DoubleArray(EQ_BANDS_HZ.size * 4 * 2)
    private var eqPreamp = 1.0
    private var eqBypass = true

    // Delay and reverb
    private val echo = EchoKernel()
    private var appliedEffects: AudioEffects? = null
    private var reverbPreset: ReverbPreset? = null
    private var reverbMix = 0f
    private var convolvers: Array<PartitionedConvolver> = emptyArray()
    private val wetLeft = FloatFifo()
    private val wetRight = FloatFifo()
    private var scratchLeft = FloatArray(0)
    private var scratchRight = FloatArray(0)

    // The other effects, at their three places in the chain.
    private val colour = StereoEffectKernel(EffectStage.COLOUR)
    private val headphone = StereoEffectKernel(EffectStage.HEADPHONE)
    private val outputMix = StereoEffectKernel(EffectStage.OUTPUT)

    // Crossfade filter, one filter per channel so the stereo path allocates nothing per sample.
    private val djLeft = BiquadFilter()
    private val djRight = BiquadFilter()
    private var djApplied = Triple(0f, BiquadFilter.FilterType.LOW_PASS, 0)

    private val pitchShifter = PitchShifter()
    private val eightD = EightDKernel(settings.orbit)

    // A crossfade's volume and DJ sweep, worked out here per sample, on the clock of the audio being
    // rendered. Stepped from the main thread, a volume moved in jumps (+6 dB at a time at the start of a
    // fade-in) whenever the main thread got round to it.
    @Volatile private var fade: Fade? = null

    fun markStarted() = eightD.markStarted()

    fun startFade(
        durationMs: Long,
        fadeIn: Boolean,
    ) {
        fade = Fade(fadeIn, durationMs.coerceAtLeast(1).toDouble(), TimeSource.Monotonic.markNow())
    }

    fun endFade() {
        fade = null
    }

    /** The tap's format, as AVPlayer reports it; the engine calls [configure] directly. */
    fun prepare(
        maxFrames: Int,
        format: AudioStreamBasicDescription,
    ) {
        val rate = format.mSampleRate.toInt()
        channelCount = format.mChannelsPerFrame.toInt()
        val isFloat = format.mFormatFlags and kAudioFormatFlagIsFloat != 0u && format.mBitsPerChannel == 32u
        nonInterleaved = format.mFormatFlags and kAudioFormatFlagIsNonInterleaved != 0u
        Logger.i(
            "AudioTap",
            "prepare: ${rate}Hz ch=$channelCount float=$isFloat nonInterleaved=$nonInterleaved maxFrames=$maxFrames",
        )
        configure(rate, maxFrames)
        supported = isFloat && rate > 0 && channelCount in 1..2
    }

    /** Sizes every buffer and builds the reverb for the settings in force, before any audio arrives. */
    fun configure(
        sampleRate: Int,
        maxFrames: Int,
    ) {
        this.sampleRate = sampleRate
        val frames = maxFrames.coerceAtLeast(4_096)
        left = FloatArray(frames)
        right = FloatArray(frames)
        scratchLeft = FloatArray(frames + PartitionedConvolver.PARTITION_SIZE)
        scratchRight = FloatArray(frames + PartitionedConvolver.PARTITION_SIZE)
        echo.configure(sampleRate, 2)
        // Only the video tap can be one channel wide; a song is two from its decoder on.
        val channels = if (channelCount == 1) 1 else 2
        colour.configure(sampleRate, channels)
        headphone.configure(sampleRate, channels)
        outputMix.configure(sampleRate, channels)
        appliedEq = null
        appliedEffects = null
        reverbPreset = null
        convolvers = emptyArray()
        djApplied = Triple(0f, BiquadFilter.FilterType.LOW_PASS, 0)
        if (shiftsPitch) pitchShifter.configure(sampleRate, frames)
        // Building the reverb (an impulse response and its FFTs) here keeps that work off the render thread.
        syncEffects()
        colour.sync(settings.effects)
        headphone.sync(settings.effects)
        outputMix.sync(settings.effects)
        flush()
        supported = sampleRate > 0
    }

    fun unprepare() {
        supported = false
        echo.reset()
        convolvers = emptyArray()
        wetLeft.clear()
        wetRight.clear()
    }

    /** A seek or a new stream: drop every history, keep the 8D phase (Android does the same). */
    fun flush() {
        eqState.fill(0.0)
        echo.flush()
        colour.flush()
        headphone.flush()
        convolvers.forEach { it.flush() }
        primeWet()
        djLeft.reset()
        djRight.reset()
        pitchShifter.reset()
    }

    /** AVPlayer's audio tap: [list] holds [frames] of float PCM, processed in place. */
    fun processBufferList(
        frames: Int,
        list: CPointer<AudioBufferList>,
        startOfStream: Boolean,
    ) {
        if (!supported || frames <= 0 || frames > left.size) return
        if (startOfStream) flush()
        val buffers = list.pointed
        val bufferCount = buffers.mNumberBuffers.toInt()
        if (bufferCount == 0) return
        val first: AudioBuffer = buffers.mBuffers[0]
        val l = first.mData?.reinterpret<FloatVar>() ?: return
        val r: CPointer<FloatVar>? =
            if (nonInterleaved && channelCount == 2 && bufferCount > 1) buffers.mBuffers[1].mData?.reinterpret() else null
        val interleavedStereo = !nonInterleaved && channelCount == 2

        // Read into the working arrays; a mono source is processed as two equal channels.
        for (i in 0 until frames) {
            val a: Float
            val b: Float
            if (interleavedStereo) {
                a = l[i * 2]
                b = l[i * 2 + 1]
            } else {
                a = l[i]
                b = r?.get(i) ?: a
            }
            left[i] = a
            right[i] = b
        }
        process(frames)
        for (i in 0 until frames) {
            val a = left[i]
            val b = right[i]
            if (interleavedStereo) {
                l[i * 2] = a
                l[i * 2 + 1] = b
            } else if (r != null) {
                l[i] = a
                r[i] = b
            } else {
                l[i] = (a + b) * 0.5f
            }
        }
    }

    /** Runs the chain over the first [frames] of [left] and [right], in place. */
    fun process(frames: Int) {
        if (!supported || frames <= 0 || frames > left.size) return
        // The fade's gain at both ends of this buffer, ramped across it.
        val currentFade = fade
        var fadeGain = 1f
        var fadeStep = 0f
        if (currentFade != null) {
            val startProgress = currentFade.progress(0.0)
            fadeGain = currentFade.gain(startProgress)
            fadeStep = (currentFade.gain(currentFade.progress(frames * 1000.0 / sampleRate)) - fadeGain) / frames
            if (djFilterEnabled) {
                val sweep = IosAutoMix.sigmoid(startProgress)
                djCutoffHz =
                    if (djFilterType == BiquadFilter.FilterType.LOW_PASS) {
                        IosAutoMix.exponentialInterpolate(IosAutoMix.LPF_START_HZ, IosAutoMix.LPF_END_HZ, sweep)
                    } else {
                        IosAutoMix.exponentialInterpolate(IosAutoMix.HPF_START_HZ, IosAutoMix.HPF_END_HZ, sweep)
                    }
            }
        }

        applyEqualizer(frames)
        applyStage(colour, frames)
        // One channel has one sweep, the left one, as on Android. The reverb after it is stereo again, and
        // both of its sides go into the one channel on the way out.
        if (channelCount == 1 && !colour.isBypassed) left.copyInto(right, 0, 0, frames)
        applyDelayAndReverb(frames)
        applyStage(headphone, frames)
        applyDjFilter(frames)
        if (shiftsPitch) pitchShifter.process(left, right, frames, settings.pitch)
        applyEightD(frames)
        // One channel out has no sides to balance.
        if (channelCount != 1) applyStage(outputMix, frames)
        val gain = normalizeGain
        for (i in 0 until frames) {
            left[i] = limit(left[i] * gain * fadeGain)
            right[i] = limit(right[i] * gain * fadeGain)
            fadeGain += fadeStep
        }
    }

    private fun applyEqualizer(frames: Int) {
        val curve = settings.eq
        if (curve !== appliedEq) {
            appliedEq = curve
            if (curve.isFlat) {
                if (!eqBypass) eqState.fill(0.0)
                eqBypass = true
            } else {
                eqPreamp = 10.0.pow(curve.preampDb / 20.0)
                val nyquist = sampleRate / 2.0
                EQ_BANDS_HZ.forEachIndexed { index, centre ->
                    val gainDb = if (centre < nyquist) curve.bandsDb.getOrElse(index) { 0f }.toDouble() else 0.0
                    val a = 10.0.pow(gainDb / 40.0)
                    val w0 = 2.0 * PI * centre / sampleRate
                    val cosW0 = cos(w0)
                    val alpha = sin(w0) / (2.0 * EQ_Q)
                    val a0 = 1.0 + alpha / a
                    val o = index * 5
                    eqCoefficients[o] = (1.0 + alpha * a) / a0
                    eqCoefficients[o + 1] = (-2.0 * cosW0) / a0
                    eqCoefficients[o + 2] = (1.0 - alpha * a) / a0
                    eqCoefficients[o + 3] = (-2.0 * cosW0) / a0
                    eqCoefficients[o + 4] = (1.0 - alpha / a) / a0
                }
                eqBypass = false
            }
        }
        if (eqBypass) return
        for (i in 0 until frames) {
            left[i] = eqSample(left[i] * eqPreamp, 0).toFloat()
            right[i] = eqSample(right[i] * eqPreamp, 1).toFloat()
        }
    }

    private fun eqSample(
        input: Double,
        channel: Int,
    ): Double {
        var sample = input
        var c = 0
        var s = channel * EQ_BANDS_HZ.size * 4
        while (c < eqCoefficients.size) {
            val x1 = eqState[s]
            val x2 = eqState[s + 1]
            val y1 = eqState[s + 2]
            val y2 = eqState[s + 3]
            val out =
                eqCoefficients[c] * sample + eqCoefficients[c + 1] * x1 + eqCoefficients[c + 2] * x2 -
                    eqCoefficients[c + 3] * y1 - eqCoefficients[c + 4] * y2
            eqState[s] = sample
            eqState[s + 1] = x1
            eqState[s + 2] = out
            eqState[s + 3] = y1
            sample = out
            c += 5
            s += 4
        }
        return sample
    }

    /** Takes on new delay and reverb settings; a new reverb preset builds its impulse response here. */
    private fun syncEffects() {
        val effects = settings.effects
        if (effects !== appliedEffects) {
            appliedEffects = effects
            echo.sync(effects)
            val reverb = effects.reverb
            if (reverb == null) {
                if (convolvers.isNotEmpty()) convolvers.forEach { it.reset() }
                convolvers = emptyArray()
                reverbPreset = null
            } else {
                reverbMix = reverb.mix.coerceIn(0f, 1f)
                if (reverb.preset != reverbPreset) {
                    val impulse = ReverbImpulseResponse.generate(reverb.preset, sampleRate)
                    convolvers = arrayOf(PartitionedConvolver(impulse.left), PartitionedConvolver(impulse.right))
                    reverbPreset = reverb.preset
                    primeWet()
                }
            }
        }
    }

    private fun applyDelayAndReverb(frames: Int) {
        syncEffects()
        if (!echo.isBypassed) {
            echo.beginBuffer()
            for (i in 0 until frames) {
                left[i] = echo.processInterleaved(toPcm16(left[i])) / PCM16_SCALE
                right[i] = echo.processInterleaved(toPcm16(right[i])) / PCM16_SCALE
            }
        }

        if (convolvers.size == 2) {
            left.copyInto(scratchLeft, 0, 0, frames)
            right.copyInto(scratchRight, 0, 0, frames)
            convolvers[0].write(scratchLeft, 0, frames)
            convolvers[1].write(scratchRight, 0, frames)
            val produced = convolvers[0].availableOutput
            if (produced > 0) {
                convolvers[0].read(scratchLeft, 0, produced)
                convolvers[1].read(scratchRight, 0, produced)
                wetLeft.push(scratchLeft, produced)
                wetRight.push(scratchRight, produced)
            }
            // Primed with one partition of silence, the queue always holds a whole buffer (see primeWet).
            if (wetLeft.size >= frames && wetRight.size >= frames) {
                wetLeft.pop(scratchLeft, frames)
                wetRight.pop(scratchRight, frames)
                val dry = 1f - reverbMix
                for (i in 0 until frames) {
                    left[i] = left[i] * dry + scratchLeft[i] * reverbMix
                    right[i] = right[i] * dry + scratchRight[i] * reverbMix
                }
            }
        }
    }

    /**
     * The convolver hands back audio a whole partition at a time, while a tap must return exactly the
     * frames it was given. One partition of silence ahead of the wet path makes every buffer whole; the
     * reverb then reaches the ear ~85 ms after the dry signal, a pre-delay rather than a gap.
     */
    private fun primeWet() {
        wetLeft.clear()
        wetRight.clear()
        if (convolvers.isNotEmpty()) {
            wetLeft.pushZeros(PartitionedConvolver.PARTITION_SIZE)
            wetRight.pushZeros(PartitionedConvolver.PARTITION_SIZE)
        }
    }

    private fun applyDjFilter(frames: Int) {
        if (!djFilterEnabled) return
        val wanted = Triple(djCutoffHz, djFilterType, sampleRate)
        if (wanted != djApplied) {
            djLeft.updateCoefficients(cutoffHz = wanted.first, sampleRate = sampleRate, type = wanted.second)
            djRight.updateCoefficients(cutoffHz = wanted.first, sampleRate = sampleRate, type = wanted.second)
            djApplied = wanted
        }
        for (i in 0 until frames) {
            left[i] = djLeft.processSampleMono(left[i].toDouble()).toFloat()
            right[i] = djRight.processSampleMono(right[i].toDouble()).toFloat()
        }
    }

    private fun applyStage(
        stage: StereoEffectKernel,
        frames: Int,
    ) {
        stage.sync(settings.effects)
        if (stage.isBypassed) return
        for (i in 0 until frames) {
            stage.process(left[i].toDouble(), right[i].toDouble())
            left[i] = stage.left.toFloat()
            right[i] = stage.right.toFloat()
        }
    }

    private fun applyEightD(frames: Int) {
        eightD.beginBuffer(sampleRate)
        if (eightD.isBypassed) return
        for (i in 0 until frames) {
            eightD.process(left[i].toDouble(), right[i].toDouble())
            left[i] = eightD.left.toFloat()
            right[i] = eightD.right.toFloat()
        }
    }

    private companion object {
        const val PCM16_SCALE = 32_768f

        fun toPcm16(sample: Float): Int = (sample * PCM16_SCALE).toInt().coerceIn(-32_768, 32_767)

        /** Linear up to 0.9 of full scale, then bends smoothly into ±1 instead of clipping. */
        fun limit(sample: Float): Float {
            val magnitude = abs(sample)
            if (magnitude <= 0.9f) return sample
            val bent = 0.9f + 0.1f * tanh(((magnitude - 0.9f) / 0.1f).toDouble()).toFloat()
            return if (sample < 0) -bent else bent
        }
    }
}

/** An equal-power crossfade curve on the monotonic clock. */
private class Fade(
    val fadeIn: Boolean,
    val durationMs: Double,
    val startedAt: TimeSource.Monotonic.ValueTimeMark,
) {
    /** 0..1, [aheadMs] after now. */
    fun progress(aheadMs: Double): Float {
        val elapsedMs = startedAt.elapsedNow().inWholeMicroseconds / 1_000.0
        return ((elapsedMs + aheadMs) / durationMs).coerceIn(0.0, 1.0).toFloat()
    }

    fun gain(progress: Float): Float {
        val angle = progress * PI / 2
        return (if (fadeIn) sin(angle) else cos(angle)).toFloat()
    }
}

/** A growable float queue; grows while reverb settles, then only moves its contents. */
private class FloatFifo {
    private var data = FloatArray(0)
    private var head = 0
    private var tail = 0
    val size: Int get() = tail - head

    fun push(
        source: FloatArray,
        count: Int,
    ) {
        ensure(count)
        source.copyInto(data, tail, 0, count)
        tail += count
    }

    fun pushZeros(count: Int) {
        ensure(count)
        data.fill(0f, tail, tail + count)
        tail += count
    }

    fun pop(
        target: FloatArray,
        count: Int,
    ) {
        data.copyInto(target, 0, head, head + count)
        head += count
        if (head == tail) clear()
    }

    fun clear() {
        head = 0
        tail = 0
    }

    private fun ensure(extra: Int) {
        if (tail + extra <= data.size) return
        val kept = size
        if (kept + extra > data.size) {
            var capacity = maxOf(data.size, 8_192)
            while (capacity < kept + extra) capacity *= 2
            val grown = FloatArray(capacity)
            data.copyInto(grown, 0, head, tail)
            data = grown
        } else {
            data.copyInto(data, 0, head, tail)
        }
        head = 0
        tail = kept
    }
}

/**
 * Pitch without a speed change, frames in = frames out as a tap requires: media3's [Sonic], the
 * algorithm Android shifts pitch with, behind a fixed depth of processed frames. Sonic hands frames
 * back in bursts of pitch periods, so nothing it made is played until [depth] frames are waiting;
 * until then the dry signal plays on, and dry and shifted are crossfaded when a shift starts or ends.
 *
 * The rotating-head shifter this replaced summed two copies 30 ms apart, which cancelled each other
 * every 0.5-1 s at AutoMix's one or two semitones, and read 30 ms of silence each time it switched on.
 * ponytail: the shifted signal trails the dry one by the depth (~50-80 ms), so the crossfade at the
 * start of a shift steps back that far once; building the delay up with a slight slow-down would hide it.
 */
private class PitchShifter {
    private var sonic: Sonic? = null
    private var depth = 0
    private var crossfadeStep = 1f
    private var interleaved = FloatArray(0)
    private var shiftedLeft = FloatArray(0)
    private var shiftedRight = FloatArray(0)
    private val queuedLeft = FloatFifo()
    private val queuedRight = FloatFifo()

    /** Sonic is being fed. */
    private var running = false

    /** Its output is being played: [depth] frames were waiting before the first was taken. */
    private var playing = false

    /** 0 = dry, 1 = shifted. */
    private var mix = 0f

    fun configure(
        sampleRate: Int,
        maxFrames: Int,
    ) {
        val engine = Sonic(sampleRate, 2, maxFrames + 4 * (sampleRate / 65))
        sonic = engine
        // Sonic's backlog moves by at most a held-back window plus a period between two buffers.
        depth = engine.maxRequiredFrameCount + engine.maxPeriodFrames + 64
        crossfadeStep = 1f / (sampleRate * CROSSFADE_SECONDS).coerceAtLeast(1f)
        interleaved = FloatArray(maxFrames * 2)
        shiftedLeft = FloatArray(maxFrames)
        shiftedRight = FloatArray(maxFrames)
        // Grown here, once, so the render thread does not allocate.
        queuedLeft.pushZeros(depth + maxFrames * 3)
        queuedRight.pushZeros(depth + maxFrames * 3)
        reset()
    }

    fun reset() {
        sonic?.flush()
        queuedLeft.clear()
        queuedRight.clear()
        running = false
        playing = false
        mix = 0f
    }

    fun process(
        l: FloatArray,
        r: FloatArray,
        frames: Int,
        ratio: Float,
    ) {
        val engine = sonic ?: return
        val shift = ratio > 0f && ratio != 1f
        if (!shift && !running) return
        if (shift && !running) {
            reset()
            running = true
        }
        if (shift) engine.pitch = ratio

        for (i in 0 until frames) {
            interleaved[2 * i] = l[i]
            interleaved[2 * i + 1] = r[i]
        }
        engine.queueInput(interleaved, frames)
        while (true) {
            val got = engine.readOutput(interleaved, frames)
            if (got == 0) break
            for (i in 0 until got) {
                shiftedLeft[i] = interleaved[2 * i]
                shiftedRight[i] = interleaved[2 * i + 1]
            }
            queuedLeft.push(shiftedLeft, got)
            queuedRight.push(shiftedRight, got)
        }
        if (!playing) {
            if (queuedLeft.size < depth + frames) return
            playing = true
        }

        val available = minOf(frames, queuedLeft.size)
        queuedLeft.pop(shiftedLeft, available)
        queuedRight.pop(shiftedRight, available)
        val target = if (shift) 1f else 0f
        for (i in 0 until available) {
            mix = if (mix < target) minOf(target, mix + crossfadeStep) else maxOf(target, mix - crossfadeStep)
            l[i] += (shiftedLeft[i] - l[i]) * mix
            r[i] += (shiftedRight[i] - r[i]) * mix
        }
        if (!shift && mix == 0f) reset()
    }

    private companion object {
        const val CROSSFADE_SECONDS = 0.03f
    }
}

private fun tapInit(
    tap: MTAudioProcessingTapRef?,
    clientInfo: COpaquePointer?,
    storageOut: CPointer<COpaquePointerVar>?,
) {
    storageOut?.pointed?.value = clientInfo
}

private fun tapFinalize(tap: MTAudioProcessingTapRef?) {
    MTAudioProcessingTapGetStorage(tap)?.asStableRef<TrackAudioProcessor>()?.dispose()
}

private fun tapPrepare(
    tap: MTAudioProcessingTapRef?,
    maxFrames: CMItemCount,
    format: CPointer<AudioStreamBasicDescription>?,
) {
    val processor = MTAudioProcessingTapGetStorage(tap)?.asStableRef<TrackAudioProcessor>()?.get() ?: return
    processor.prepare(maxFrames.toInt(), format?.pointed ?: return)
}

private fun tapUnprepare(tap: MTAudioProcessingTapRef?) {
    MTAudioProcessingTapGetStorage(tap)?.asStableRef<TrackAudioProcessor>()?.get()?.unprepare()
}

private fun tapProcess(
    tap: MTAudioProcessingTapRef?,
    numberFrames: CMItemCount,
    flags: MTAudioProcessingTapFlags,
    bufferList: CPointer<AudioBufferList>?,
    numberFramesOut: CPointer<CMItemCountVar>?,
    flagsOut: CPointer<MTAudioProcessingTapFlagsVar>?,
) {
    memScoped {
        val range = alloc<platform.CoreMedia.CMTimeRange>()
        val status = MTAudioProcessingTapGetSourceAudio(tap, numberFrames, bufferList, flagsOut, range.ptr, numberFramesOut)
        if (status != 0 || bufferList == null) return
        val processor = MTAudioProcessingTapGetStorage(tap)?.asStableRef<TrackAudioProcessor>()?.get() ?: return
        val frames = numberFramesOut?.pointed?.value ?: numberFrames
        val start = (flagsOut?.pointed?.value ?: 0u) and kMTAudioProcessingTapFlag_StartOfStream != 0u
        processor.processBufferList(frames.toInt(), bufferList, start)
    }
}

/**
 * Puts [processor] on [item]'s audio [track], taken from the item's asset. Call it before the item goes
 * into a player: on an item that is already playing it rebuilds the audio chain, silent for ~0.1 s.
 */
internal fun attachAudioTap(
    item: AVPlayerItem,
    track: AVAssetTrack,
    processor: TrackAudioProcessor,
): Boolean {
    val tap: MTAudioProcessingTapRef =
        memScoped {
            val callbacks = alloc<MTAudioProcessingTapCallbacks>()
            val ref = StableRef.create(processor)
            callbacks.version = kMTAudioProcessingTapCallbacksVersion_0
            callbacks.clientInfo = ref.asCPointer()
            callbacks.init = staticCFunction(::tapInit)
            callbacks.finalize = staticCFunction(::tapFinalize)
            callbacks.prepare = staticCFunction(::tapPrepare)
            callbacks.unprepare = staticCFunction(::tapUnprepare)
            callbacks.process = staticCFunction(::tapProcess)
            val out = alloc<MTAudioProcessingTapRefVar>()
            val status = MTAudioProcessingTapCreate(kCFAllocatorDefault, callbacks.ptr, kMTAudioProcessingTapCreationFlag_PreEffects, out.ptr)
            val created = out.value
            if (status != 0 || created == null) {
                ref.dispose()
                return false
            }
            created
        }
    val parameters = AVMutableAudioMixInputParameters.audioMixInputParametersWithTrack(track)
    parameters.setAudioTapProcessor(tap)
    val mix = AVMutableAudioMix.audioMix()
    mix.setInputParameters(listOf(parameters))
    item.audioMix = mix
    // The input parameters keep their own reference; the tap's finalize disposes the StableRef.
    CFRelease(tap)
    return true
}
