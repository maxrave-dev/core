@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class, kotlinx.cinterop.BetaInteropApi::class)

package com.maxrave.data.player

import com.maxrave.data.io.fileSystem
import com.maxrave.domain.mediaservice.automix.TrackStructure
import com.maxrave.domain.mediaservice.automix.TrackStructureAnalyzer
import com.maxrave.domain.mediaservice.player.BassEnvelope
import com.maxrave.domain.mediaservice.player.WAVEFORM_BARS_PER_SECOND
import com.maxrave.logger.Logger
import kotlinx.cinterop.ObjCSignatureOverride
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.usePinned
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okio.Path
import okio.Path.Companion.toPath
import platform.AVFAudio.AVFormatIDKey
import platform.AVFAudio.AVLinearPCMBitDepthKey
import platform.AVFAudio.AVLinearPCMIsBigEndianKey
import platform.AVFAudio.AVLinearPCMIsFloatKey
import platform.AVFAudio.AVLinearPCMIsNonInterleaved
import platform.AVFAudio.AVNumberOfChannelsKey
import platform.AVFAudio.AVSampleRateKey
import platform.AVFoundation.*
import platform.Foundation.*
import platform.CoreAudioTypes.kAudioFormatLinearPCM
import platform.CoreFoundation.CFRelease
import platform.CoreMedia.CMBlockBufferCopyDataBytes
import platform.CoreMedia.CMBlockBufferGetDataLength
import platform.CoreMedia.CMSampleBufferGetDataBuffer
import platform.darwin.NSObject
import platform.darwin.dispatch_queue_create
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlin.math.sqrt

/** What the 8 kHz decode of a cached track yields; see [IosAudioCache.analysis]. */
internal class TrackAnalysis(
    val waveform: FloatArray,
    val bass: BassEnvelope,
    val structure: TrackStructure?,
    /** Silent stretches long enough to skip, as start/end pairs in ms. */
    val silences: LongArray,
)

/**
 * The iOS player cache: Android's SimpleCache and mpv's cache in one. A streamed track is played through
 * a resource loader that serves bytes from a file filled front to back, so a track heard once plays again
 * with no network, and the same file is what the waveform, the bass pulse, AutoMix and skip silence read.
 *
 * Files live in Library/Caches, which iOS may purge under storage pressure; [enforceLimit] keeps the
 * total under the user's cache size by dropping the least recently played. A partly filled file does
 * not outlive the process.
 */
internal class IosAudioCache(
    /** The user's cache size in MB, -1 for no limit (LIMIT_CACHE_SIZE). */
    private val maxMegabytes: suspend () -> Long,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val directory: Path =
        ((NSSearchPathForDirectoriesInDomains(NSCachesDirectory, NSUserDomainMask, true).firstOrNull() as? String ?: "") + "/audio-cache").toPath()
    private val entries = mutableMapOf<String, Entry>()
    private val lock = Mutex()
    private val loader = Loader()
    private val loaderQueue = dispatch_queue_create("com.maxrave.simpmusic.audio-cache", null)
    private val analyses = MutableStateFlow<Map<String, TrackAnalysis>>(emptyMap())
    private val analysisJobs = mutableMapOf<String, Job>()
    private val analysisLock = Mutex()

    /** One track is decoded and measured at a time. */
    private val decodeLock = Mutex()

    /** Only touched from the loader's delegate callbacks, which AVFoundation runs on [loaderQueue]. */
    private val requestJobs = mutableMapOf<AVAssetResourceLoadingRequest, Job>()

    init {
        fileSystem().createDirectories(directory)
        // A partial file has no record of how long it should be; start such tracks over.
        fileSystem().listOrNull(directory).orEmpty().filter { it.name.endsWith(PARTIAL) }.forEach {
            fileSystem().delete(it, mustExist = false)
        }
    }

    private class Entry(
        val videoId: String,
        @kotlin.concurrent.Volatile var url: String,
    ) {
        @kotlin.concurrent.Volatile var contentLength: Long = -1

        @kotlin.concurrent.Volatile var filled: Long = 0
        var filler: Job? = null
    }

    fun completeFile(videoId: String): Path? = (directory / (key(videoId) + COMPLETE)).takeIf { fileSystem().exists(it) }

    private fun partialFile(videoId: String): Path = directory / (key(videoId) + PARTIAL)

    /** Every track whose whole audio is cached. */
    fun cachedIds(): List<String> =
        fileSystem().listOrNull(directory).orEmpty()
            .filter { it.name.endsWith(COMPLETE) }
            .mapNotNull { unkey(it.name.removeSuffix(COMPLETE)) }

    fun size(): Long = fileSystem().listOrNull(directory).orEmpty().sumOf { fileSystem().metadataOrNull(it)?.size ?: 0L }

    fun clear() {
        scope.launch {
            lock.withLock {
                entries.values.forEach { it.filler?.cancel() }
                entries.clear()
            }
            fileSystem().listOrNull(directory).orEmpty().forEach { fileSystem().delete(it, mustExist = false) }
            analyses.value = emptyMap()
        }
    }

    fun remove(videoId: String) {
        scope.launch {
            lock.withLock { entries.remove(videoId)?.filler?.cancel() }
            completeFile(videoId)?.let { fileSystem().delete(it, mustExist = false) }
            fileSystem().delete(partialFile(videoId), mustExist = false)
            analyses.value -= videoId
        }
    }

    /**
     * The URL AVPlayer should open for [videoId]: the cached file when it is whole, otherwise an asset
     * served by the loader below from [remoteUrl], which starts filling the cache as a side effect.
     */
    fun asset(
        videoId: String,
        remoteUrl: String,
    ): AVURLAsset {
        completeFile(videoId)?.let {
            touch(it)
            // Files cached before the repair existed still carry the doubled length.
            repairFragmentedDurations(it)
            return AVURLAsset(uRL = NSURL.fileURLWithPath(it.toString()), options = null)
        }
        val asset = AVURLAsset(uRL = NSURL.URLWithString("$SCHEME://audio/$videoId")!!, options = null)
        asset.resourceLoader.setDelegate(loader, loaderQueue)
        scope.launch { fill(videoId, remoteUrl) }
        return asset
    }

    /** Fetch the whole of [videoId] into the cache ahead of time, for the next track in the queue. */
    fun prefetch(
        videoId: String,
        remoteUrl: String,
    ) {
        if (completeFile(videoId) != null) return
        scope.launch { fill(videoId, remoteUrl) }
    }

    private suspend fun entry(videoId: String): Entry? = lock.withLock { entries[videoId] }

    /** Starts (once) the sequential download that grows the partial file until it is whole. */
    private suspend fun fill(
        videoId: String,
        remoteUrl: String,
    ) {
        val entry =
            lock.withLock {
                val existing = entries[videoId]
                if (existing != null) {
                    existing.url = remoteUrl
                    if (existing.filler?.isActive == true) return
                    existing
                } else {
                    Entry(videoId, remoteUrl).also { entries[videoId] = it }
                }
            }
        entry.filler =
            scope.launch {
                val partial = partialFile(videoId)
                try {
                    if (!fileSystem().exists(partial)) NSFileManager.defaultManager.createFileAtPath(partial.toString(), null, null)
                    entry.filled = fileSystem().metadataOrNull(partial)?.size ?: 0L
                    while (isActive) {
                        if (entry.contentLength in 0..entry.filled) break
                        val (data, total) = fetchRange(entry.url, entry.filled, entry.filled + CHUNK - 1)
                        if (total != null) entry.contentLength = total
                        if (data.length.toLong() == 0L) break
                        val handle = NSFileHandle.fileHandleForWritingAtPath(partial.toString()) ?: error("Cannot open cache file")
                        try {
                            handle.seekToOffset(entry.filled.toULong(), null)
                            if (!handle.writeData(data, null)) error("Cannot write cache file")
                        } finally {
                            handle.closeAndReturnError(null)
                        }
                        // The first chunk holds the moov; repair it before the loader may serve it.
                        if (entry.filled == 0L) repairFragmentedDurations(partial)
                        entry.filled += data.length.toLong()
                    }
                    if (entry.contentLength > 0 && entry.filled >= entry.contentLength) {
                        val complete = directory / (key(videoId) + COMPLETE)
                        fileSystem().atomicMove(partial, complete)
                        enforceLimit(keep = videoId)
                    }
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (error: Exception) {
                    Logger.w(TAG, "Cache fill stopped for $videoId at ${entry.filled}/${entry.contentLength}: ${error.message}")
                }
            }
    }

    private suspend fun enforceLimit(keep: String) {
        val limitMb = maxMegabytes()
        if (limitMb < 0) return
        val limit = limitMb * 1024 * 1024
        val files =
            fileSystem().listOrNull(directory).orEmpty()
                .filter { it.name.endsWith(COMPLETE) && unkey(it.name.removeSuffix(COMPLETE)) != keep }
                .map { it to (fileSystem().metadataOrNull(it)?.lastModifiedAtMillis ?: 0L) }
                .sortedBy { it.second }
        var total = size()
        for ((file, _) in files) {
            if (total <= limit) break
            total -= fileSystem().metadataOrNull(file)?.size ?: 0L
            fileSystem().delete(file, mustExist = false)
        }
    }

    private fun touch(file: Path) {
        NSFileManager.defaultManager.setAttributes(mapOf(NSFileModificationDate to NSDate()), ofItemAtPath = file.toString(), error = null)
    }

    /** One loader for every streamed asset; requests carry the video id in their URL. */
    private inner class Loader :
        NSObject(),
        AVAssetResourceLoaderDelegateProtocol {
        @ObjCSignatureOverride
        override fun resourceLoader(
            resourceLoader: AVAssetResourceLoader,
            shouldWaitForLoadingOfRequestedResource: AVAssetResourceLoadingRequest,
        ): Boolean {
            val request = shouldWaitForLoadingOfRequestedResource
            val videoId = request.request.URL?.lastPathComponent ?: return false
            requestJobs.entries.removeAll { !it.value.isActive }
            requestJobs[request] = scope.launch { serve(videoId, request) }
            return true
        }

        @ObjCSignatureOverride
        override fun resourceLoader(
            resourceLoader: AVAssetResourceLoader,
            didCancelLoadingRequest: AVAssetResourceLoadingRequest,
        ) {
            requestJobs.remove(didCancelLoadingRequest)?.cancel()
        }
    }

    private suspend fun serve(
        videoId: String,
        request: AVAssetResourceLoadingRequest,
    ) {
        try {
            var entry = entry(videoId)
            var waited = 0
            while (entry == null && waited < 100) {
                delay(20)
                waited++
                entry = entry(videoId)
            }
            entry ?: error("No source for $videoId")
            // The total size arrives with the first chunk; a request asking only for it waits for that.
            while (entry.contentLength < 0) {
                if (entry.filler?.isActive != true) {
                    val (_, total) = fetchRange(entry.url, 0, 1)
                    if (total != null) entry.contentLength = total else error("Unknown content length")
                } else {
                    delay(20)
                }
            }
            request.contentInformationRequest?.let {
                it.contentType = "public.mpeg-4-audio"
                it.contentLength = entry.contentLength
                it.byteRangeAccessSupported = true
            }
            val dataRequest = request.dataRequest
            if (dataRequest == null) {
                request.finishLoading()
                return
            }
            var offset = dataRequest.requestedOffset
            val end =
                if (dataRequest.requestsAllDataToEndOfResource) {
                    entry.contentLength
                } else {
                    minOf(entry.contentLength, dataRequest.requestedOffset + dataRequest.requestedLength)
                }
            while (offset < end) {
                currentCoroutineContextEnsureActive()
                val filled = entry.filled
                val whole = completeFile(videoId)
                when {
                    whole != null || offset < filled -> {
                        val available = if (whole != null) end else minOf(end, filled)
                        val count = minOf(available - offset, SERVE_CHUNK)
                        val path = whole ?: partialFile(videoId)
                        val data = readFile(path, offset, count) ?: error("Cannot read cache")
                        dataRequest.respondWithData(data)
                        offset += data.length.toLong()
                        if (data.length.toLong() == 0L) break
                    }
                    entry.filler?.isActive == true && offset - filled < AHEAD_WAIT -> delay(25)
                    else -> {
                        // Far ahead of the fill (a seek): fetch straight from the network, uncached.
                        val (fetched, _) = fetchRange(entry.url, offset, minOf(end, offset + SERVE_CHUNK) - 1)
                        if (fetched.length.toLong() == 0L) break
                        val data = if (offset == 0L) fetched.withFragmentedDurationsZeroed() else fetched
                        dataRequest.respondWithData(data)
                        offset += data.length.toLong()
                    }
                }
            }
            request.finishLoading()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            Logger.w(TAG, "Serving $videoId failed: ${error.message}")
            request.finishLoadingWithError(null)
        }
    }

    private suspend fun currentCoroutineContextEnsureActive() = kotlinx.coroutines.currentCoroutineContext().ensureActive()

    private fun readFile(
        path: Path,
        offset: Long,
        count: Long,
    ): NSData? {
        val handle = NSFileHandle.fileHandleForReadingAtPath(path.toString()) ?: return null
        return try {
            handle.seekToOffset(offset.toULong(), null)
            handle.readDataUpToLength(count.toULong(), null)
        } finally {
            handle.closeAndReturnError(null)
        }
    }

    /** A byte range of [url], plus the total size from Content-Range when the server sends one. */
    private suspend fun fetchRange(
        url: String,
        from: Long,
        toInclusive: Long,
    ): Pair<NSData, Long?> =
        suspendCancellableCoroutine { continuation ->
            val remote = NSURL.URLWithString(url)
            if (remote == null) {
                continuation.resumeWithException(IllegalArgumentException("Invalid stream URL"))
                return@suspendCancellableCoroutine
            }
            val request = NSMutableURLRequest.requestWithURL(remote)
            request.setValue("bytes=$from-$toInclusive", forHTTPHeaderField = "Range")
            val task =
                NSURLSession.sharedSession.dataTaskWithRequest(request) { data, response, error ->
                    if (!continuation.isActive) return@dataTaskWithRequest
                    val http = response as? NSHTTPURLResponse
                    val status = http?.statusCode?.toInt() ?: 0
                    if (error != null || data == null || status !in 200..299) {
                        continuation.resumeWithException(IllegalStateException(error?.localizedDescription ?: "HTTP $status"))
                    } else {
                        val total =
                            http?.valueForHTTPHeaderField("Content-Range")?.substringAfterLast('/')?.toLongOrNull()
                                ?: if (status == 200) data.length.toLong() else null
                        continuation.resume(data to total)
                    }
                }
            continuation.invokeOnCancellation { task.cancel() }
            task.resume()
        }

    // ---------- Analysis ----------

    fun analysisOf(videoId: String): TrackAnalysis? = analyses.value[videoId]

    /**
     * The analysis of [videoId], decoding the cached or downloaded file once it is whole. Waits for the
     * cache fill when one is running; null when there is no file to read.
     */
    suspend fun analysis(
        videoId: String,
        downloaded: Path?,
    ): TrackAnalysis? {
        analyses.value[videoId]?.let { return it }
        var source = downloaded?.takeIf { fileSystem().exists(it) } ?: completeFile(videoId)
        while (source == null) {
            val entry = entry(videoId) ?: return null
            if (entry.filler?.isActive != true && completeFile(videoId) == null) return null
            delay(250)
            source = completeFile(videoId)
        }
        // A doubled length would stretch the waveform and the AutoMix structure over twice the track.
        repairFragmentedDurations(source)
        val job =
            analysisLock.withLock {
                analysisJobs[videoId]?.takeIf { it.isActive } ?: scope.launch {
                    val analysis = decodeLock.withLock { decode8k(source)?.let(::analyze) } ?: return@launch
                    analyses.value = (analyses.value + (videoId to analysis)).let { map ->
                        // Keep the most recent few; a track's analysis is cheap to rebuild from its file.
                        if (map.size > MAX_ANALYSES) map.entries.drop(map.size - MAX_ANALYSES).associate { it.key to it.value } else map
                    }
                }.also { analysisJobs[videoId] = it }
            }
        job.join()
        return analyses.value[videoId]
    }

    suspend fun awaitAnalysis(videoId: String): TrackAnalysis = analyses.first { it.containsKey(videoId) }.getValue(videoId)

    /** Mono 16-bit PCM at the analyzer's 8 kHz, at most [MAX_ANALYSIS_SECONDS] of it. */
    private suspend fun decode8k(path: Path): ShortArray? =
        withContext(Dispatchers.IO) {
            val asset = AVURLAsset(uRL = NSURL.fileURLWithPath(path.toString()), options = null)
            val track = asset.tracksWithMediaType(AVMediaTypeAudio).firstOrNull() as? AVAssetTrack ?: return@withContext null
            val reader = AVAssetReader.assetReaderWithAsset(asset, null) ?: return@withContext null
            val settings =
                mapOf<Any?, Any?>(
                    AVFormatIDKey!! to NSNumber(unsignedInt = kAudioFormatLinearPCM),
                    AVSampleRateKey!! to NSNumber(double = TrackStructureAnalyzer.SAMPLE_RATE.toDouble()),
                    AVNumberOfChannelsKey!! to NSNumber(int = 1),
                    AVLinearPCMBitDepthKey!! to NSNumber(int = 16),
                    AVLinearPCMIsFloatKey!! to NSNumber(bool = false),
                    AVLinearPCMIsBigEndianKey!! to NSNumber(bool = false),
                    AVLinearPCMIsNonInterleaved!! to NSNumber(bool = false),
                )
            val output = AVAssetReaderTrackOutput.assetReaderTrackOutputWithTrack(track, settings)
            reader.addOutput(output)
            if (!reader.startReading()) return@withContext null
            val limit = MAX_ANALYSIS_SECONDS * TrackStructureAnalyzer.SAMPLE_RATE
            var samples = ShortArray(TrackStructureAnalyzer.SAMPLE_RATE * 300)
            var count = 0
            while (count < limit) {
                ensureActive()
                val buffer = output.copyNextSampleBuffer() ?: break
                try {
                    val block = CMSampleBufferGetDataBuffer(buffer) ?: continue
                    val bytes = CMBlockBufferGetDataLength(block).toInt()
                    val frames = minOf(bytes / 2, limit - count)
                    if (count + frames > samples.size) samples = samples.copyOf(maxOf(samples.size * 2, count + frames))
                    samples.usePinned { pinned ->
                        CMBlockBufferCopyDataBytes(block, 0u, (frames * 2).toULong(), pinned.addressOf(count))
                    }
                    count += frames
                } finally {
                    CFRelease(buffer)
                }
            }
            reader.cancelReading()
            if (count == 0) null else samples.copyOf(count)
        }

    private fun analyze(pcm: ShortArray): TrackAnalysis {
        val rate = TrackStructureAnalyzer.SAMPLE_RATE
        // Waveform: RMS per bar, against the loudest bar, as Android's WaveformReader stores it.
        val perBar = (rate / WAVEFORM_BARS_PER_SECOND).toInt()
        val bars = FloatArray((pcm.size + perBar - 1) / perBar)
        for (bar in bars.indices) {
            var sum = 0.0
            val from = bar * perBar
            val to = minOf(pcm.size, from + perBar)
            for (i in from until to) {
                val s = pcm[i] / 32768.0
                sum += s * s
            }
            bars[bar] = sqrt(sum / (to - from).coerceAtLeast(1)).toFloat()
        }
        val loudest = bars.maxOrNull()?.takeIf { it > 0f } ?: 1f
        for (i in bars.indices) bars[i] = bars[i] / loudest

        val bass = BassEnvelope()
        val microsPerSample = 1_000_000L / rate
        for (i in pcm.indices) bass.add(i * microsPerSample, pcm[i] / 32768f, rate)

        // Silence: 20 ms frames under -40 dBFS, kept when a run lasts long enough to be worth a seek.
        val frame = rate / 50
        val threshold = (32768 * 0.01).toInt()
        val silences = mutableListOf<Long>()
        var runStart = -1
        var i = 0
        while (i < pcm.size) {
            val to = minOf(pcm.size, i + frame)
            var peak = 0
            for (j in i until to) {
                val v = if (pcm[j] < 0) -pcm[j] else pcm[j].toInt()
                if (v > peak) peak = v
            }
            if (peak < threshold) {
                if (runStart < 0) runStart = i
            } else if (runStart >= 0) {
                addSilence(silences, runStart, i, rate)
                runStart = -1
            }
            i = to
        }
        if (runStart >= 0) addSilence(silences, runStart, pcm.size, rate)

        val structure =
            try {
                TrackStructureAnalyzer.analyze(pcm)
            } catch (error: Exception) {
                null
            }
        return TrackAnalysis(bars, bass, structure, silences.toLongArray())
    }

    private fun addSilence(
        out: MutableList<Long>,
        startSample: Int,
        endSample: Int,
        rate: Int,
    ) {
        val startMs = startSample * 1000L / rate
        val endMs = endSample * 1000L / rate
        if (endMs - startMs >= MIN_SKIPPED_SILENCE_MS) {
            out += startMs + SILENCE_KEPT_MS
            out += endMs - SILENCE_KEPT_MS
        }
    }

    private companion object {
        const val TAG = "IosAudioCache"
        const val SCHEME = "simpcache"
        const val COMPLETE = ".m4a"
        const val PARTIAL = ".part"
        const val CHUNK = 2L * 1024 * 1024
        const val SERVE_CHUNK = 256L * 1024
        const val AHEAD_WAIT = 2L * 1024 * 1024
        const val MAX_ANALYSES = 8
        const val MAX_ANALYSIS_SECONDS = 15 * 60

        // ponytail: only gaps of a second or more are skipped (by seeking); Android's processor also
        // trims short pauses inside a track, which a seek per gap would make choppy.
        const val MIN_SKIPPED_SILENCE_MS = 1_000L
        const val SILENCE_KEPT_MS = 100L

        fun key(videoId: String): String = videoId.encodeToByteArray().joinToString("") { (it.toInt() and 0xff).toString(16).padStart(2, '0') }

        fun unkey(name: String): String? =
            runCatching {
                name.chunked(2).map { it.toInt(16).toByte() }.toByteArray().decodeToString()
            }.getOrNull()
    }
}
