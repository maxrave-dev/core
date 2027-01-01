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

package com.maxrave.data.player.engine

import com.maxrave.data.player.IosAudioSettings
import com.maxrave.data.player.TrackAudioProcessor
import com.maxrave.logger.Logger
import kotlinx.cinterop.BooleanVar
import kotlinx.cinterop.CPointer
import kotlinx.cinterop.FloatVar
import kotlinx.cinterop.get
import kotlinx.cinterop.pointed
import kotlinx.cinterop.reinterpret
import kotlinx.cinterop.set
import kotlinx.cinterop.value
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import platform.AVFAudio.AVAudioUnitTimePitch
import platform.CoreAudioTypes.AudioBufferList
import kotlin.concurrent.Volatile
import kotlin.math.log2

/**
 * Decoded PCM between one producer (the decoding coroutine) and one consumer (the render thread). The
 * two counters only grow, and each side writes its own: the producer fills before it moves [written],
 * the consumer reads before it moves [read], so neither ever sees a half-written frame.
 */
internal class PcmRing(
    private val capacity: Int,
) {
    private val left = FloatArray(capacity)
    private val right = FloatArray(capacity)

    @Volatile var written: Long = 0
        private set

    @Volatile var read: Long = 0
        private set

    val available: Int get() = (written - read).toInt()
    val space: Int get() = capacity - available

    fun write(
        l: FloatArray,
        r: FloatArray,
        from: Int,
        count: Int,
    ) {
        var at = written
        for (i in from until from + count) {
            val k = (at % capacity).toInt()
            left[k] = l[i]
            right[k] = r[i]
            at++
        }
        written = at
    }

    fun read(
        l: FloatArray,
        r: FloatArray,
        count: Int,
    ): Int {
        val n = minOf(count, available)
        var at = read
        for (i in 0 until n) {
            val k = (at % capacity).toInt()
            l[i] = left[k]
            r[i] = right[k]
            at++
        }
        read = at
        return n
    }
}

/** One run of a track from one position: what a load or a seek starts. */
internal class DeckStream(
    /** The frame (at [ENGINE_SAMPLE_RATE]) the first decoded frame is heard at. */
    val startFrame: Long,
    val processor: TrackAudioProcessor,
) {
    val ring = PcmRing(RING_FRAMES)

    @Volatile var producerDone = false

    /** Every frame was handed to the engine. */
    @Volatile var finished = false

    /** The engine asked for frames the decoder has not made yet. */
    @Volatile var starved = false

    @Volatile var error: String? = null
    var job: Job? = null

    private companion object {
        const val RING_FRAMES = ENGINE_SAMPLE_RATE * 6
    }
}

/**
 * One deck of the engine: an AVAudioSourceNode fed from [PcmRing], then an AVAudioUnitTimePitch for speed
 * and pitch. Every method but [render] runs on the main thread; [render] runs on the render thread and
 * reads only [stream] and [playing], each a single volatile read.
 */
internal class EngineDeck(
    private val settings: IosAudioSettings,
    private val heard: HeardLevels,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    @Volatile var stream: DeckStream? = null
        private set

    /** Pulling frames: false holds the deck silent where it is (paused, or a crossfade's next track waiting). */
    @Volatile var playing = false

    var mediaId: String? = null
        private set
    var processor: TrackAudioProcessor? = null
        private set
    private var source: AudioByteSource? = null
    private var index: Fmp4Index? = null

    /** Bumped by [load] and [stop], so a load that loses the race leaves nothing behind. */
    private var loads = 0

    private var timePitch: AVAudioUnitTimePitch? = null
    private var rate = 1f
    private var pitchCents = 0f

    // Render thread only.
    private var lastRendered: DeckStream? = null

    val durationMs: Long get() = index?.durationMs ?: 0L

    val starved: Boolean get() = stream?.starved == true

    val finished: Boolean get() = stream?.finished == true

    /** An error that has also run the deck dry: what was decoded before it still plays out. */
    val failure: String? get() = stream?.let { if (it.error != null && it.ring.available == 0) it.error else null }

    /** The position heard now: frames handed to the engine, less what the output still holds. */
    fun positionMs(outputLatencySeconds: Double): Long {
        val s = stream ?: return 0
        val held = (outputLatencySeconds * rate + (timePitch?.latency ?: 0.0)) * ENGINE_SAMPLE_RATE
        val frame = maxOf(s.startFrame.toDouble(), s.startFrame + s.ring.read - held)
        return (frame * 1000 / ENGINE_SAMPLE_RATE).toLong()
    }

    val bufferedMs: Long get() = stream?.let { (it.startFrame + it.ring.written) * 1000 / ENGINE_SAMPLE_RATE } ?: 0L

    /** The engine built (or rebuilt) this deck's time-pitch unit; it takes the deck's current speed and pitch. */
    fun attach(unit: AVAudioUnitTimePitch) {
        timePitch = unit
        unit.rate = rate
        unit.pitch = pitchCents
    }

    /**
     * Speed and pitch as ratios. AVAudioUnitTimePitch takes new values between two render cycles with no
     * gap, and at 1 and 1 it passes the audio through unchanged (measured: 151.7 dB against bypass).
     */
    fun setTempo(
        speed: Float,
        pitch: Float,
    ) {
        rate = speed.coerceIn(1f / 32, 32f)
        pitchCents = (1200 * log2(pitch.coerceAtLeast(0.01f))).coerceIn(-2400f, 2400f)
        timePitch?.rate = rate
        timePitch?.pitch = pitchCents
    }

    /**
     * Opens [source] for [mediaId] and starts decoding at [positionMs]; returns once enough is decoded to
     * start, or throws when the file cannot be read. The deck owns [source] from here, whatever happens.
     */
    suspend fun load(
        source: AudioByteSource,
        mediaId: String,
        positionMs: Long,
        processor: TrackAudioProcessor,
    ) {
        stop()
        val token = ++loads
        try {
            val index = withContext(Dispatchers.IO) { readFmp4Index(source) }
            currentCoroutineContext().ensureActive()
            if (token != loads) throw CancellationException("Superseded")
            this.source = source
            this.index = index
            this.mediaId = mediaId
            this.processor = processor
        } catch (error: Throwable) {
            source.close()
            throw error
        }
        val stream = start(positionMs)
        if (!awaitBuffered(stream, null)) throw CancellationException("Superseded")
        stream.error?.takeIf { stream.ring.available == 0 }?.let { error(it) }
    }

    /** Starts over at [positionMs] (a seek): what is queued is dropped and decoding restarts there. */
    fun seek(positionMs: Long): DeckStream? {
        if (index == null) return null
        return start(positionMs)
    }

    /** Waits until [stream] has enough to play (or ended); false when it was replaced or [timeoutMs] ran out. */
    suspend fun awaitBuffered(
        stream: DeckStream,
        timeoutMs: Long?,
    ): Boolean {
        val ready =
            suspend {
                while (this.stream === stream && stream.ring.available < START_FRAMES && !stream.producerDone && stream.error == null) {
                    delay(POLL_MS)
                }
                this.stream === stream
            }
        return if (timeoutMs == null) ready() else withTimeoutOrNull(timeoutMs) { ready() } ?: false
    }

    /** Silences the deck and lets go of its track. */
    fun stop() {
        loads++
        playing = false
        stream?.job?.cancel()
        stream = null
        source?.close()
        source = null
        index = null
        mediaId = null
        processor = null
    }

    fun release() {
        stop()
        scope.cancel()
    }

    private fun start(positionMs: Long): DeckStream {
        val index = index!!
        val processor = processor!!
        stream?.job?.cancel()
        val stream = DeckStream(positionMs.coerceAtLeast(0) * ENGINE_SAMPLE_RATE / 1000, processor)
        val source = source!!
        val id = mediaId
        stream.job =
            scope.launch {
                try {
                    feed(stream, source, index, positionMs.coerceAtLeast(0), id)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (error: Throwable) {
                    Logger.w(TAG, "Decoding $mediaId stopped: ${error.message}")
                    stream.error = error.message ?: "Unable to decode this track"
                }
            }
        this.stream = stream
        return stream
    }

    /** Decodes from the fragment holding [positionMs] (or the one before, to settle the decoder) to the end. */
    private suspend fun feed(
        stream: DeckStream,
        source: AudioByteSource,
        index: Fmp4Index,
        positionMs: Long,
        mediaId: String?,
    ) {
        val track = index.track
        val timescale = track.timescale
        val target = track.mediaTime + positionMs * timescale / 1000
        val decoder = AacDecoder(track.cookie)
        var first = index.fragments.indexOfLast { it.time <= target }.coerceAtLeast(0)
        if (first > 0 && (target - index.fragments[first].time) * ENGINE_SAMPLE_RATE / timescale < PREROLL_FRAMES) first--
        // Frames decoded before the target, dropped; known once the first sample's time is.
        var skip = -1L
        for (f in first until index.fragments.size) {
            val samples = readFragment(source, index.fragments[f].offset, track)
            if (samples.isEmpty()) continue
            if (skip < 0) skip = ((target - samples.first().time) * ENGINE_SAMPLE_RATE / timescale).coerceAtLeast(0)
            val base = samples.first().offset
            val last = samples.last()
            val bytes = source.read(base, (last.offset + last.size - base).toInt())
            for (batch in samples.chunked(BATCH_PACKETS)) {
                skip = push(stream, decoder, decoder.decode(bytes, base, batch), skip, mediaId)
            }
        }
        push(stream, decoder, decoder.decode(ByteArray(0), 0, emptyList(), endOfStream = true), skip, mediaId)
        stream.producerDone = true
    }

    /** Puts [frames] of the decoder's output into the ring past the first [skip]; returns what is left to skip. */
    private suspend fun push(
        stream: DeckStream,
        decoder: AacDecoder,
        frames: Int,
        skip: Long,
        mediaId: String?,
    ): Long {
        var from = skip.coerceIn(0, frames.toLong()).toInt()
        while (from < frames) {
            while (stream.ring.space == 0) delay(POLL_MS)
            val count = minOf(frames - from, stream.ring.space)
            if (mediaId != null) heard.add(mediaId, stream.startFrame + stream.ring.written, decoder.left, decoder.right, from, count)
            stream.ring.write(decoder.left, decoder.right, from, count)
            from += count
        }
        return (skip - frames).coerceAtLeast(0)
    }

    /** AVAudioSourceNode's render block: [frames] of stereo float into [output]. */
    fun render(
        isSilence: CPointer<BooleanVar>?,
        frames: Int,
        output: CPointer<AudioBufferList>?,
    ): Int {
        val list = output?.pointed ?: return 0
        val l = list.mBuffers[0].mData?.reinterpret<FloatVar>() ?: return 0
        val r = (if (list.mNumberBuffers > 1u) list.mBuffers[1].mData?.reinterpret<FloatVar>() else null) ?: l
        val s = stream
        if (s == null || !playing) {
            for (i in 0 until frames) {
                l[i] = 0f
                r[i] = 0f
            }
            isSilence?.pointed?.value = true
            return 0
        }
        val p = s.processor
        // A new track or a seek: the effects' histories belong to the audio before it.
        if (s !== lastRendered) {
            lastRendered = s
            p.flush()
        }
        var done = 0
        while (done < frames) {
            val chunk = minOf(frames - done, p.maxFrames)
            val got = s.ring.read(p.left, p.right, chunk)
            if (got < chunk) {
                p.left.fill(0f, got, chunk)
                p.right.fill(0f, got, chunk)
                if (s.producerDone) {
                    if (s.ring.available == 0) s.finished = true
                } else {
                    s.starved = true
                }
            } else {
                s.starved = false
            }
            p.process(chunk)
            for (i in 0 until chunk) {
                l[done + i] = p.left[i]
                r[done + i] = p.right[i]
            }
            done += chunk
        }
        return 0
    }

    companion object {
        private const val TAG = "EngineDeck"
        private const val POLL_MS = 20L

        /** Decoded before a load or a seek counts as ready: a quarter of a second. */
        private const val START_FRAMES = ENGINE_SAMPLE_RATE / 4

        /** Audio decoded ahead of a seek target so the decoder has settled by then. */
        private const val PREROLL_FRAMES = 4_096L

        /** AAC packets decoded per call. */
        const val BATCH_PACKETS = 64

        /** Frames AVAudioSourceNode may ask for at once, at most; also the processor's working size. */
        const val MAX_RENDER_FRAMES = 4_096
    }
}
