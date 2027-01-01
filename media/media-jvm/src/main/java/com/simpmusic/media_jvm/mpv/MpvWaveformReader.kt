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

package com.simpmusic.media_jvm.mpv

import com.maxrave.domain.mediaservice.automix.TrackStructure
import com.maxrave.domain.mediaservice.automix.TrackStructureAnalyzer
import com.maxrave.domain.mediaservice.player.BassEnvelope
import com.maxrave.domain.mediaservice.player.MUSIC_LEVELS_PER_SECOND
import com.maxrave.domain.mediaservice.player.MusicLevels
import com.maxrave.domain.mediaservice.player.WAVEFORM_BARS_PER_SECOND
import com.maxrave.domain.mediaservice.player.WaveformProgress
import com.maxrave.logger.Logger
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.Closeable
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.channels.FileChannel
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.nio.file.StandardOpenOption
import kotlin.math.pow
import kotlin.math.roundToInt

/**
 * Builds the SoundCloud style's waveform on Desktop, matching Android's WaveformReader: one level per
 * 1 / [WAVEFORM_BARS_PER_SECOND] s, each 0..1 against the loudest bar, kept under ~/.simpmusic/waveforms.
 *
 * mpv shares no cache between handles, so the track's audio is played once more through a second,
 * silent handle. A lavfi chain resamples it to 8 kHz mono 16-bit, cuts it into one frame per bar,
 * measures each frame's RMS with `astats`, and `ametadata` prints the values to a file that is read
 * incrementally while decoding. The audio that comes out of the chain goes to `ao=pcm`, which writes
 * it raw to a second file as fast as it decodes (a 4-minute track in under a second): that copy is
 * what AutoMix's [TrackStructureAnalyzer] reads, and its result is kept beside the waveform as
 * `<id>.mix`. Every bundled slice carries ao_pcm.
 *
 * The chain needs `asetnsamples`, `astats` and `ametadata`. The macOS and Windows slices carry every
 * FFmpeg filter; the Linux slice carries only its whitelist (scripts/mpv-linux/Dockerfile). On a slice
 * without them the graph fails, nothing is written, and the caller gets null: a flat line.
 */
internal object MpvWaveformReader {
    private const val TAG = "Waveform"
    private const val SAMPLE_RATE = TrackStructureAnalyzer.SAMPLE_RATE
    private val SAMPLES_PER_BAR = (SAMPLE_RATE / WAVEFORM_BARS_PER_SECOND).roundToInt()
    private const val SAMPLES_PER_SLOT = SAMPLE_RATE / MUSIC_LEVELS_PER_SECOND

    // A stream that has not ended in this long is not worth holding a decoder for.
    private const val TIMEOUT_MS = 120_000L

    // Silence still draws a sliver, as on Android, so the line never breaks.
    private const val MIN_LEVEL = 0.04f

    // AutoMix analyses songs; past this a track is a mix or an episode (see WaveformReader).
    private const val MAX_ANALYSIS_BYTES = 15L * 60 * SAMPLE_RATE * 2

    // One decode at a time: the waveform and AutoMix ask for the same tracks, into the same files.
    private val decodeLock = Mutex()
    private val progress = WaveformProgress()
    private val UNSAFE_FILE_CHARS = Regex("[^A-Za-z0-9_-]")

    private val dir: File by lazy {
        File(System.getProperty("user.home"), ".simpmusic" + File.separator + "waveforms").apply { mkdirs() }
    }

    /**
     * The stored waveform for [mediaId], or one measured from [sourceUrl]'s audio. [sourceUrl] is only
     * asked when nothing is stored, so a track heard before costs no network at all.
     */
    suspend fun read(
        mediaId: String,
        onProgress: (FloatArray) -> Unit,
        sourceUrl: suspend () -> String?,
    ): FloatArray? =
        withContext(Dispatchers.IO) {
            val name = mediaId.replace(UNSAFE_FILE_CHARS, "_")
            progress.observe(mediaId, onProgress) {
                storedBars(name) ?: decodeLock.withLock { storedBars(name) ?: measure(mediaId, name, sourceUrl)?.bars }
            }
        }

    /** AutoMix's measurements of the track, from the same decode as the waveform; null when it has none. */
    suspend fun structure(
        mediaId: String,
        sourceUrl: suspend () -> String?,
    ): TrackStructure? =
        withContext(Dispatchers.IO) {
            val name = mediaId.replace(UNSAFE_FILE_CHARS, "_")
            val stored = File(dir, "$name.mix")
            dropOutdated(stored)
            if (stored.isFile) return@withContext TrackStructure.decode(stored.readText())
            decodeLock.withLock {
                if (stored.isFile) TrackStructure.decode(stored.readText()) else measure(mediaId, name, sourceUrl)?.structure
            }
        }

    /** A `.mix` written by an older analysis is deleted so the track is measured again; an empty one stays. */
    private fun dropOutdated(stored: File) {
        if (stored.isFile && stored.length() > 0 && TrackStructure.decode(stored.readText()) == null) stored.delete()
    }

    private fun storedBars(name: String): FloatArray? {
        val stored = File(dir, "$name.wf")
        if (!stored.isFile || stored.length() == 0L) return null
        val bytes = stored.readBytes()
        return FloatArray(bytes.size) { (bytes[it].toInt() and 0xFF) / 255f }
    }

    /**
     * The lyrics background's bass levels for [mediaId], stored or measured by the same decode as the
     * waveform. A track measured before bass was, has a `.wf` but no `.bass`, and is decoded once more.
     */
    suspend fun bass(
        mediaId: String,
        sourceUrl: suspend () -> String?,
    ): BassEnvelope? =
        withContext(Dispatchers.IO) {
            val name = mediaId.replace(UNSAFE_FILE_CHARS, "_")
            val stored = File(dir, "$name.bass")
            if (stored.isFile) return@withContext storedBass(stored)
            decodeLock.withLock {
                if (stored.isFile) storedBass(stored) else measure(mediaId, name, sourceUrl)?.bass
            }
        }

    /** Empty means measured and found unusable (too long, unreadable), so it is not decoded again. */
    private fun storedBass(stored: File): BassEnvelope? {
        val bytes = stored.readBytes().takeIf { it.isNotEmpty() } ?: return null
        return BassEnvelope.fromLevels(FloatArray(bytes.size) { (bytes[it].toInt() and 0xFF) / 255f })
    }

    /** How loud the bands of [mediaId] are, kept as `<id>.sound` and measured the way [bass] is. */
    suspend fun levels(
        mediaId: String,
        sourceUrl: suspend () -> String?,
    ): MusicLevels? =
        withContext(Dispatchers.IO) {
            val name = mediaId.replace(UNSAFE_FILE_CHARS, "_")
            val stored = File(dir, "$name.sound")
            if (stored.isFile) return@withContext storedLevels(stored)
            decodeLock.withLock {
                if (stored.isFile) storedLevels(stored) else measure(mediaId, name, sourceUrl)?.levels
            }
        }

    /** The track being decoded, and how loud what is decoded of it is. */
    @Volatile
    private var soFar: Pair<String, MusicLevels>? = null

    /** What [levels] will tell of a track whose decode is still under way, as far as that has come. */
    fun levelsSoFar(mediaId: String): MusicLevels? = soFar?.takeIf { it.first == mediaId }?.second

    private fun storedLevels(stored: File): MusicLevels? = stored.readBytes().takeIf { it.isNotEmpty() }?.let(MusicLevels::fromBytes)

    private class Measured(
        val bars: FloatArray,
        val structure: TrackStructure?,
        val bass: BassEnvelope?,
        val levels: MusicLevels?,
    )

    private suspend fun measure(
        mediaId: String,
        name: String,
        sourceUrl: suspend () -> String?,
    ): Measured? {
        val url = sourceUrl()
        if (url == null) {
            Logger.d(TAG, "No playable audio URL for $mediaId yet")
            return null
        }
        val levels = File(dir, "$name.levels")
        val pcm = File(dir, "$name.pcm")
        try {
            levels.delete()
            pcm.delete()
            val bandsReader = BandsReader(pcm)

            // Kept apart from the waveform, as the rest below is.
            fun readBands(written: Boolean) =
                runCatching { bandsReader.catchUp(written) }
                    .getOrDefault(ByteArray(0))
                    .also { if (it.isNotEmpty()) soFar = mediaId to MusicLevels.fromBytes(it) }
            if (!decode(url, levels, pcm, { readBands(written = false) }) { progress.publish(mediaId, it) }) return null
            val bands = readBands(written = true)
            val bars = parse(levels)
            if (bars == null) {
                Logger.w(TAG, "Measured $mediaId but read no levels back")
                return null
            }
            progress.publish(mediaId, bars)
            File(dir, "$name.wf").writeBytes(ByteArray(bars.size) { (bars[it] * 255f).toInt().coerceIn(0, 255).toByte() })
            val samples = pcm.takeIf { it.isFile && it.length() in 2..MAX_ANALYSIS_BYTES }
            // Kept apart from the waveform: a failure here must not cost the bars already measured.
            val structure = samples?.let { runCatching { PcmFile(it).use { read -> TrackStructureAnalyzer.analyze(read) } }.getOrNull() }
            val bass = samples?.let { runCatching { PcmFile(it).use { read -> bassOf(read) } }.getOrNull() }
            // Written even when empty, so a track found unusable is not decoded again for AutoMix.
            File(dir, "$name.mix").writeText(structure?.encode().orEmpty())
            File(dir, "$name.bass").writeBytes(bass?.let(::encodeBass) ?: ByteArray(0))
            // Read without the lock by whoever finds it there, so it appears whole. A disk that is full costs only the file.
            val sound = File(dir, "$name.sound.part")
            runCatching {
                sound.writeBytes(bands)
                Files.move(sound.toPath(), File(dir, "$name.sound").toPath(), StandardCopyOption.REPLACE_EXISTING)
            }.onFailure {
                Logger.w(TAG, "The levels of $mediaId were not kept: ${it.javaClass.simpleName}")
                sound.delete()
            }
            Logger.d(
                TAG,
                "AutoMix measured $mediaId: " +
                    (structure?.let { "${it.bpm} BPM, intro ends ${it.introEndMs} ms, last chorus ends ${it.lastChorusEndMs} ms, music ends ${it.musicEndMs} ms" } ?: "nothing usable"),
            )
            return Measured(bars, structure, bass, bands.takeIf { it.isNotEmpty() }?.let(MusicLevels::fromBytes))
        } finally {
            progress.clear(mediaId)
            soFar = null
            levels.delete()
            pcm.delete()
        }
    }

    private fun bassOf(samples: TrackStructureAnalyzer.Pcm): BassEnvelope =
        BassEnvelope().apply {
            for (index in 0 until samples.size) add(index * 1_000_000L / SAMPLE_RATE, samples[index] / 32768f, SAMPLE_RATE)
        }

    /** Measures the bands of [pcm], also while that is still being written. */
    private class BandsReader(
        private val pcm: File,
    ) {
        private val levels = MusicLevels()
        private var read = 0

        /** Reads on from where it stopped, whole slots only until the file is [written], and tells all of it as kept. */
        fun catchUp(written: Boolean): ByteArray {
            if (pcm.length() >= 2L) {
                PcmFile(pcm).use { samples ->
                    val ready = if (written) samples.size else samples.size - samples.size % SAMPLES_PER_SLOT
                    for (index in read until ready) levels.add(index * 1_000_000L / SAMPLE_RATE, samples[index] / 32768f, SAMPLE_RATE)
                    read = maxOf(read, ready)
                }
            }
            return levels.toBytes()
        }
    }

    /** One byte per slot against the loudest; the pulse only compares slots with each other. */
    private fun encodeBass(bass: BassEnvelope): ByteArray {
        val levels = bass.levels()
        val peak = levels.maxOrNull()?.takeIf { it > 0f } ?: return ByteArray(0)
        return ByteArray(levels.size) { (levels[it] / peak * 255f).toInt().coerceIn(0, 255).toByte() }
    }

    /**
     * ao_pcm's output: raw 16-bit little-endian samples, no header (`ao-pcm-waveheader=no`). Read a piece at a time: a
     * song is 4 MB, and arrays of that size made the heap grow with every one measured.
     */
    private class PcmFile(
        file: File,
    ) : TrackStructureAnalyzer.Pcm,
        Closeable {
        private val channel = FileChannel.open(file.toPath(), StandardOpenOption.READ)
        private val piece = ByteBuffer.allocate(1 shl 16).order(ByteOrder.LITTLE_ENDIAN).limit(0)
        private var first = 0
        override val size = (channel.size() / 2).toInt()

        override fun get(index: Int): Short {
            var at = (index - first) * 2
            if (at < 0 || at + 2 > piece.limit()) {
                piece.clear()
                do {
                    val read = channel.read(piece, index * 2L + piece.position())
                } while (read > 0 && piece.hasRemaining())
                piece.flip()
                first = index
                at = 0
            }
            return piece.getShort(at)
        }

        override fun close() = channel.close()
    }

    /**
     * Plays [url] through a silent handle that writes one RMS line per bar to [levels] and the audio to [pcm].
     * [onStep] runs every now and then while it does.
     */
    private suspend fun decode(
        url: String,
        levels: File,
        pcm: File,
        onStep: () -> Unit,
        onProgress: suspend (FloatArray) -> Unit,
    ): Boolean {
        val lib = MpvLibrary.INSTANCE ?: return false
        val ctx = lib.mpv_create() ?: return false
        try {
            fun option(
                name: String,
                value: String,
            ): Boolean {
                val rc = lib.mpv_set_option_string(ctx, name, value)
                if (rc < 0) Logger.w(TAG, "mpv_set_option_string($name) failed: ${lib.mpv_error_string(rc)}")
                return rc >= 0
            }
            option("terminal", "no")
            // Absent from lua-less builds, where it is off anyway.
            lib.mpv_set_option_string(ctx, "ytdl", "no")
            option("vid", "no")
            option("vo", "null")
            if (!option("ao", "pcm")) return false
            if (!option("ao-pcm-file", pcm.absolutePath)) return false
            option("ao-pcm-waveheader", "no")
            // It decodes as fast as it reads, so all it holds ahead is waste: up to 150 MB, the whole song, by default.
            option("demuxer-max-bytes", (2 * 1024 * 1024).toString())
            option("demuxer-max-back-bytes", "0")
            // Same reconnect behaviour as the playing handles (see MpvPlayer.create).
            option("stream-lavf-o", "reconnect=1,reconnect_streamed=1,reconnect_delay_max=30")
            val graph =
                "lavfi=[aresample=$SAMPLE_RATE,aformat=sample_fmts=s16:channel_layouts=mono," +
                    "asetnsamples=n=$SAMPLES_PER_BAR:p=0,astats=metadata=1:reset=1," +
                    "ametadata=mode=print:key=lavfi.astats.1.RMS_level:direct=1:file=${lavfiEscapePath(levels.absolutePath)}]:o=[threads=1]"
            if (!option("af", graph)) return false
            if (lib.mpv_initialize(ctx) < 0) return false
            lib.readNoCertificates(ctx)
            if (lib.mpv_command(ctx, arrayOf("loadfile", StreamRelay.wrap(url), null)) < 0) return false
            val deadline = System.currentTimeMillis() + TIMEOUT_MS
            var nextProgressAt = 0L
            var levelsLength = 0L
            var publishedBars = 0
            while (System.currentTimeMillis() < deadline) {
                currentCoroutineContext().ensureActive()
                val now = System.currentTimeMillis()
                if (now >= nextProgressAt) {
                    nextProgressAt = now + 250L
                    onStep()
                    val length = levels.length()
                    if (length > levelsLength) {
                        levelsLength = length
                        parse(levels)?.let { bars ->
                            if (bars.size > publishedBars) {
                                onProgress(bars)
                                publishedBars = bars.size
                            }
                        }
                    }
                }
                val pointer = lib.mpv_wait_event(ctx, 0.25) ?: continue
                val event = MpvEvent(pointer).apply { read() }
                when (event.event_id) {
                    MpvEventId.END_FILE -> {
                        val endFile = event.data?.let { MpvEventEndFile(it).apply { read() } }
                        if (endFile?.reason == MpvEndFileReason.EOF) return true
                        // An error here is how a slice without the three filters shows up, too.
                        Logger.w(TAG, "Measuring stopped early: reason ${endFile?.reason}, ${endFile?.error?.let { lib.mpv_error_string(it) }}")
                        return false
                    }
                    MpvEventId.SHUTDOWN -> return false
                }
            }
            Logger.w(TAG, "Gave up measuring after ${TIMEOUT_MS / 1000} s")
            return false
        } finally {
            // Tear down before the final parse/cache write; incomplete output is never cached.
            lib.mpv_terminate_destroy(ctx)
        }
    }

    /**
     * Reads ametadata's print output: a `frame:… pts_time:<s>` line, then `…RMS_level=<dBFS>` for that
     * frame ("-inf" for digital silence). Each frame is one bar, placed by its own time.
     */
    private fun parse(levels: File): FloatArray? {
        if (!levels.isFile) return null
        val values = HashMap<Int, Float>()
        var time = -1.0
        // The writer can be in the middle of a line: only complete records count as loaded audio.
        levels.readText().substringBeforeLast('\n', "").lineSequence().forEach { line ->
            val pts = line.substringAfter("pts_time:", "").trim()
            if (pts.isNotEmpty()) {
                time = pts.toDoubleOrNull() ?: -1.0
                return@forEach
            }
            val db = line.substringAfter("RMS_level=", "").trim()
            if (db.isNotEmpty() && time >= 0.0) {
                values[(time * WAVEFORM_BARS_PER_SECOND).roundToInt()] = db.toDoubleOrNull()?.let { 10.0.pow(it / 20.0).toFloat() } ?: 0f
            }
        }
        if (values.isEmpty()) return null
        val rms = FloatArray(values.keys.max() + 1) { values[it] ?: 0f }
        val loudest = rms.max().takeIf { it > 0f } ?: return null
        return FloatArray(rms.size) { (rms[it] / loudest).coerceIn(MIN_LEVEL, 1f) }
    }
}
