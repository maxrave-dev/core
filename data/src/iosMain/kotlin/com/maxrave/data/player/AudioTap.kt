@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package com.maxrave.data.player

import com.maxrave.logger.Logger
import com.maxrave.data.player.dsp.BiquadFilter
import com.maxrave.data.player.dsp.EchoKernel
import com.maxrave.data.player.dsp.EightDKernel
import com.maxrave.data.player.dsp.PartitionedConvolver
import com.maxrave.domain.data.player.AudioEffects
import com.maxrave.domain.data.player.EightDOrbit
import com.maxrave.domain.data.player.ReverbImpulseResponse
import com.maxrave.domain.data.player.ReverbPreset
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
import kotlin.math.floor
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

    /** Pitch as a ratio, 1 = unchanged. Speed is AVPlayer's rate; pitch alone has to happen here. */
    @Volatile var pitch: Float = 1f

    val orbit = EightDOrbit()
}

/**
 * One player item's audio chain, in Android's order: equalizer, delay, reverb, the crossfade's DJ
 * filter, pitch, 8D, then the normalisation gain. AVPlayer hands it float PCM in place; everything
 * here runs on AVFoundation's render thread, so nothing in [process] allocates once prepared.
 */
internal class TrackAudioProcessor(
    private val settings: IosAudioSettings,
) {
    /** Linear gain from the track's loudness; above 1 the output is soft-limited instead of clipped. */
    @Volatile var normalizeGain: Float = 1f

    @Volatile var djFilterEnabled: Boolean = false

    @Volatile var djCutoffHz: Float = 20_000f

    @Volatile var djFilterType: BiquadFilter.FilterType = BiquadFilter.FilterType.LOW_PASS

    /** AutoMix key shift on the outgoing track, on top of the user pitch. */
    @Volatile var extraPitch: Float = 1f

    /** Peak of the last buffer, 0..1, for the skip-silence check. */
    @Volatile var lastPeak: Float = 1f
        private set

    /** Source time, in seconds, of the end of the last buffer processed. */
    @Volatile var lastSourceSeconds: Double = 0.0
        private set

    private var sampleRate = 0
    private var channelCount = 0
    private var supported = false
    private var nonInterleaved = true
    private var left = FloatArray(0)
    private var right = FloatArray(0)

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

    // Crossfade filter, one filter per channel so the stereo path allocates nothing per sample.
    private val djLeft = BiquadFilter()
    private val djRight = BiquadFilter()
    private var djApplied = Triple(0f, BiquadFilter.FilterType.LOW_PASS, 0)

    private val pitchShifter = PitchShifter()
    private val eightD = EightDKernel(settings.orbit)

    // A crossfade's volume and DJ sweep, worked out here per sample. Stepping AVPlayer.volume from the
    // main thread moved it in jumps (+6 dB at a time at the start of a fade-in) whenever the main thread
    // got round to it.
    @Volatile private var fade: Fade? = null

    fun markStarted() = eightD.markStarted()

    /** Silent until [startFade]: the incoming track of a crossfade, already playing but not heard yet. */
    fun cue() {
        fade = Fade.CUED
    }

    fun startFade(
        durationMs: Long,
        fadeIn: Boolean,
    ) {
        fade = Fade(fadeIn, durationMs.coerceAtLeast(1).toDouble(), TimeSource.Monotonic.markNow())
    }

    fun endFade() {
        fade = null
    }

    fun prepare(
        maxFrames: Int,
        format: AudioStreamBasicDescription,
    ) {
        sampleRate = format.mSampleRate.toInt()
        channelCount = format.mChannelsPerFrame.toInt()
        val isFloat = format.mFormatFlags and kAudioFormatFlagIsFloat != 0u && format.mBitsPerChannel == 32u
        nonInterleaved = format.mFormatFlags and kAudioFormatFlagIsNonInterleaved != 0u
        supported = isFloat && sampleRate > 0 && channelCount in 1..2
        Logger.i(
            "AudioTap",
            "prepare: ${sampleRate}Hz ch=$channelCount float=$isFloat nonInterleaved=$nonInterleaved maxFrames=$maxFrames supported=$supported",
        )
        val frames = maxFrames.coerceAtLeast(4_096)
        left = FloatArray(frames)
        right = FloatArray(frames)
        scratchLeft = FloatArray(frames + PartitionedConvolver.PARTITION_SIZE)
        scratchRight = FloatArray(frames + PartitionedConvolver.PARTITION_SIZE)
        echo.configure(sampleRate, 2)
        appliedEq = null
        appliedEffects = null
        reverbPreset = null
        convolvers = emptyArray()
        djApplied = Triple(0f, BiquadFilter.FilterType.LOW_PASS, 0)
        pitchShifter.configure(sampleRate)
        flush()
    }

    fun unprepare() {
        supported = false
        echo.reset()
        convolvers = emptyArray()
        wetLeft.clear()
        wetRight.clear()
    }

    /** A seek or a new stream: drop every history, keep the 8D phase (Android does the same). */
    private fun flush() {
        eqState.fill(0.0)
        echo.flush()
        convolvers.forEach { it.flush() }
        primeWet()
        djLeft.reset()
        djRight.reset()
        pitchShifter.reset()
    }

    fun process(
        frames: Int,
        list: CPointer<AudioBufferList>,
        startOfStream: Boolean,
        sourceEndSeconds: Double,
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
        var peak = 0f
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
            val m = maxOf(abs(a), abs(b))
            if (m > peak) peak = m
        }
        lastPeak = peak
        lastSourceSeconds = sourceEndSeconds

        // The fade's gain at both ends of this buffer, ramped across it.
        val currentFade = fade
        var fadeGain = 1f
        var fadeStep = 0f
        if (currentFade != null) {
            val startProgress = currentFade.progress(0.0)
            fadeGain = currentFade.gain(startProgress)
            fadeStep = (currentFade.gain(currentFade.progress(frames * 1000.0 / sampleRate)) - fadeGain) / frames
            if (djFilterEnabled && currentFade.started) {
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
        applyDelayAndReverb(frames)
        applyDjFilter(frames)
        pitchShifter.process(left, right, frames, settings.pitch * extraPitch)
        applyEightD(frames)
        val gain = normalizeGain

        for (i in 0 until frames) {
            val a = limit(left[i] * gain * fadeGain)
            val b = limit(right[i] * gain * fadeGain)
            fadeGain += fadeStep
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

    private fun applyDelayAndReverb(frames: Int) {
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

/** An equal-power crossfade curve on the monotonic clock; [startedAt] null holds it at its start. */
private class Fade(
    val fadeIn: Boolean,
    val durationMs: Double,
    val startedAt: TimeSource.Monotonic.ValueTimeMark?,
) {
    val started get() = startedAt != null

    /** 0..1, [aheadMs] after now. */
    fun progress(aheadMs: Double): Float {
        val start = startedAt ?: return 0f
        val elapsedMs = start.elapsedNow().inWholeMicroseconds / 1_000.0
        return ((elapsedMs + aheadMs) / durationMs).coerceIn(0.0, 1.0).toFloat()
    }

    fun gain(progress: Float): Float {
        val angle = progress * PI / 2
        return (if (fadeIn) sin(angle) else cos(angle)).toFloat()
    }

    companion object {
        val CUED = Fade(fadeIn = true, durationMs = 1.0, startedAt = null)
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
 * Pitch without a speed change, frames in = frames out as a tap requires: two read heads sweep a
 * short delay line at the pitch ratio, each faded by a sine window half a period apart, so their sum
 * keeps constant power.
 *
 * ponytail: a rotating-head shifter, not Android's Sonic; it warbles a little past ±4 semitones.
 * Port Sonic if pitch shifting becomes a feature people lean on.
 */
private class PitchShifter {
    private val left = FloatArray(RING)
    private val right = FloatArray(RING)
    private var write = 0
    private var delay = 0.0
    private var window = 2_048.0

    fun configure(sampleRate: Int) {
        // ~60 ms grains: long enough to keep bass whole, short enough not to smear transients.
        window = (sampleRate * 0.06).coerceIn(256.0, (RING - 4).toDouble())
        reset()
    }

    fun reset() {
        left.fill(0f)
        right.fill(0f)
        write = 0
        delay = 0.0
    }

    fun process(
        l: FloatArray,
        r: FloatArray,
        frames: Int,
        ratio: Float,
    ) {
        if (ratio == 1f || ratio <= 0f) {
            if (delay != 0.0) reset()
            return
        }
        val step = 1.0 - ratio
        for (i in 0 until frames) {
            left[write] = l[i]
            right[write] = r[i]
            delay += step
            if (delay >= window) delay -= window
            if (delay < 0) delay += window
            val d2 = (delay + window / 2).let { if (it >= window) it - window else it }
            val g1 = sin(PI * delay / window).toFloat()
            val g2 = sin(PI * d2 / window).toFloat()
            l[i] = g1 * read(left, delay) + g2 * read(left, d2)
            r[i] = g1 * read(right, delay) + g2 * read(right, d2)
            write = (write + 1) and MASK
        }
    }

    private fun read(
        ring: FloatArray,
        delaySamples: Double,
    ): Float {
        val position = write - delaySamples
        val whole = floor(position).toInt()
        val t = (position - whole).toFloat()
        val a = ring[whole and MASK]
        val b = ring[(whole + 1) and MASK]
        return a + (b - a) * t
    }

    private companion object {
        const val RING = 8_192
        const val MASK = RING - 1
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
        val endSeconds =
            if (range.start.timescale > 0) {
                (range.start.value + range.duration.value).toDouble() / range.start.timescale
            } else {
                -1.0
            }
        processor.process(frames.toInt(), bufferList, start, endSeconds)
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
