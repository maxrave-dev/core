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

package com.maxrave.media3.service.download

import android.content.Context
import androidx.core.net.toUri
import androidx.media3.common.util.UnstableApi
import androidx.media3.database.DatabaseProvider
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.ResolvingDataSource
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.datasource.cache.SimpleCache
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.dash.manifest.DashManifestParser
import androidx.media3.exoplayer.offline.Download
import androidx.media3.exoplayer.offline.DownloadManager
import androidx.media3.exoplayer.offline.DownloadNotificationHelper
import androidx.media3.exoplayer.offline.DownloadRequest
import androidx.media3.exoplayer.offline.DownloadService
import coil3.SingletonImageLoader
import coil3.request.CachePolicy
import coil3.request.ImageRequest
import com.maxrave.common.ITAG
import com.maxrave.common.MERGING_DATA_TYPE
import com.maxrave.common.QUALITY
import com.maxrave.common.VIDEO_QUALITY
import com.maxrave.media3.di.cachedStreamItag
import com.maxrave.media3.di.itagOfUrl
import com.maxrave.media3.di.recordCachedStreamItag
import com.maxrave.domain.data.entities.DownloadState
import com.maxrave.domain.data.entities.SongEntity
import com.maxrave.domain.data.player.LiveStreamRegistry
import com.maxrave.domain.extension.now
import com.maxrave.domain.manager.DataStoreManager
import com.maxrave.domain.mediaservice.handler.DownloadHandler
import com.maxrave.domain.repository.SongRepository
import com.maxrave.domain.repository.StreamRepository
import com.maxrave.domain.utils.isLive
import com.maxrave.logger.Logger
import com.maxrave.media3.extension.isFullyCached
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Runnable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.flow.lastOrNull
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import com.maxrave.ktorext.network.applyAppNetwork
import okhttp3.OkHttpClient
import java.io.ByteArrayInputStream
import java.util.concurrent.Executor
import com.maxrave.domain.data.entities.PendingDownloadEntity

@UnstableApi
internal class DownloadUtils(
    private val context: Context,
    private val playerCache: SimpleCache,
    private val downloadCache: SimpleCache,
    private val dataStoreManager: DataStoreManager,
    private val streamRepository: StreamRepository,
    private val songRepository: SongRepository,
    databaseProvider: DatabaseProvider,
    /**
     * The watch: downloads run in the process that asks for them, without [MusicDownloadService].
     * They are asked for while the app is closed, and Android 12+ refuses a service started then.
     */
    private val inProcess: Boolean = false,
) : DownloadHandler {
    private val coroutineScope = CoroutineScope(Dispatchers.IO + SupervisorJob())

    private val dataSourceFactory =
        ResolvingDataSource.Factory(
            CacheDataSource
                .Factory()
                .setCache(playerCache)
                .setUpstreamDataSourceFactory(
                    OkHttpDataSource.Factory(
                        OkHttpClient
                            .Builder()
                            .applyAppNetwork()
                            .build(),
                    ),
                ),
        ) { dataSpec ->
            val mediaId = dataSpec.key ?: error("No media id")
            Logger.d("Stream", mediaId)
            Logger.d("Stream", mediaId.startsWith(MERGING_DATA_TYPE.VIDEO).toString())
            // Already downloaded in full: hand the DataSpec back untouched so the enclosing
            // CacheDataSource reads straight off disk. Safe precisely because the whole track
            // is there — it never needs the upstream, which is the only thing the bare media id
            // in the URI cannot survive. Re-resolving here would re-fetch a track the user
            // already has.
            if (downloadCache.isFullyCached(mediaId, dataSpec.position)) {
                Logger.d("Stream", "Already downloaded $mediaId")
                return@Factory dataSpec
            }
            // Anything short of a full copy must resolve a real URL, and must never hand back
            // the incoming DataSpec: its URI is the bare media id. Skipping the bytes already on
            // disk is not this resolver's job — CacheWriter does that via cache.getCachedLength(),
            // and the CacheDataSource wrapping this resolver still serves whatever playerCache
            // holds.
            //
            // The upstream here is OkHttpDataSource (not DefaultDataSource, as on the playback
            // side), so a scheme-less URI dies in HttpUrl.parse as
            // HttpDataSourceException("Malformed URL", ERROR_CODE_FAILED_RUNTIME_CHECK) — a
            // misleading error for what is really "we could not get a stream URL". Fail loudly
            // instead, and let DownloadManager mark the download failed for the true reason.
            var dataSpecReturn: DataSpec = dataSpec
            var resolved = false
            // A download already part way (Pause all, then Resume) goes on in the quality its bytes are
            // in, whatever the download quality is now or whichever link the shared format row holds:
            // CacheWriter keeps those bytes and fetches only the rest.
            val partlyDownloaded = downloadCache.getCachedSpans(mediaId).isNotEmpty()
            val keptItag = if (partlyDownloaded) cachedStreamItag(downloadCache, mediaId) else null
            // A fresh download takes the stored link only when it is in the download quality: the format
            // row is shared with playback, which may have resolved it for another quality (mobile data).
            val wantedItag =
                when {
                    partlyDownloaded -> keptItag
                    mediaId.contains(MERGING_DATA_TYPE.VIDEO) ->
                        runBlocking {
                            VIDEO_QUALITY.itags.getOrNull(VIDEO_QUALITY.items.indexOf(dataStoreManager.videoDownloadQuality.first()))
                                ?: ITAG.VIDEO_360P
                        }
                    else -> runBlocking { QUALITY.itagOf(dataStoreManager.downloadQuality.first()) }
                }

            fun fits(url: String): Boolean = wantedItag == null || itagOfUrl(url) == wantedItag

            fun useLink(url: String) {
                // The stream the saved bytes are in is no longer offered (getStream fell back to another):
                // appended, the file would not play, so this download fails instead (it can be removed
                // and downloaded again).
                if (partlyDownloaded && keptItag != null && itagOfUrl(url) != keptItag) {
                    throw java.io.IOException("Cannot resume $mediaId: its stream (itag $keptItag) is no longer offered")
                }
                if (!partlyDownloaded) recordCachedStreamItag(downloadCache, mediaId, url)
                dataSpecReturn = dataSpec.withUri(url.toUri())
                resolved = true
            }
            runBlocking(Dispatchers.IO) {
                if (mediaId.contains(MERGING_DATA_TYPE.VIDEO)) {
                    val id = mediaId.removePrefix(MERGING_DATA_TYPE.VIDEO)
                    streamRepository.getNewFormat(id).lastOrNull()?.let {
                        val videoUrl = it.videoUrl
                        if (videoUrl != null && it.expiredTime > now() && fits(videoUrl)) {
                            Logger.d("Stream", videoUrl)
                            Logger.d("Stream", "Video from format")
                            val is403Url = streamRepository.is403Url(videoUrl).firstOrNull() != false
                            if (!is403Url) {
                                useLink(videoUrl)
                                return@runBlocking
                            }
                        }
                    }
                    streamRepository
                        .getStream(
                            dataStoreManager,
                            id,
                            isDownloading = true,
                            true,
                            keepItag = keptItag,
                        ).lastOrNull()
                        ?.let { useLink(it) }
                } else {
                    streamRepository.getNewFormat(mediaId).lastOrNull()?.let {
                        val audioUrl = it.audioUrl
                        if (audioUrl != null && it.expiredTime > now() && fits(audioUrl)) {
                            Logger.d("Stream", audioUrl)
                            Logger.d("Stream", "Audio from format")
                            val is403Url = streamRepository.is403Url(audioUrl).firstOrNull() != false
                            if (!is403Url) {
                                useLink(audioUrl)
                                return@runBlocking
                            }
                        }
                    }
                    streamRepository
                        .getStream(
                            dataStoreManager,
                            mediaId,
                            isDownloading = true,
                            isVideo = false,
                            keepItag = keptItag,
                        ).lastOrNull()
                        ?.let {
                            if (it.contains("MPD")) {
                                DashManifestParser().parse(
                                    it.toUri(),
                                    ByteArrayInputStream(it.toByteArray()),
                                )
                            }
                            useLink(it)
                        }
                }
            }
            if (!resolved) {
                // getStream hands a live broadcast no URL here (StreamRepositoryImpl), so say
                // which case this is rather than a bare "failed to resolve".
                val reason =
                    if (LiveStreamRegistry.isLive(mediaId.removePrefix(MERGING_DATA_TYPE.VIDEO))) {
                        "it is a live stream"
                    } else {
                        "failed to resolve stream URL"
                    }
                Logger.e("Stream", "Cannot download $mediaId: $reason")
                throw java.io.IOException("Cannot download $mediaId: $reason")
            }
            return@Factory dataSpecReturn
        }
    val downloadNotificationHelper =
        DownloadNotificationHelper(
            context,
            MusicDownloadService.Companion.CHANNEL_ID,
        )
    val downloadManager: DownloadManager =
        DownloadManager(
            context,
            databaseProvider,
            downloadCache,
            dataSourceFactory,
            Executor(Runnable::run),
        ).apply {
            maxParallelDownloads = if (inProcess) 2 else 20
            minRetryCount = 3
            addListener(
                MusicDownloadService.TerminalStateNotificationHelper(
                    context = context,
                    notificationHelper = downloadNotificationHelper,
                    nextNotificationId = MusicDownloadService.NOTIFICATION_ID + 1,
                    scope = coroutineScope,
                    // The watch says nothing per song either: whole playlists arrive on their own there.
                    isSmartDownload = { videoId ->
                        inProcess || songRepository.getSongById(videoId).lastOrNull()?.category == SongEntity.SMART_DOWNLOAD
                    },
                ),
            )
        }
    private var _downloads = MutableStateFlow<Map<String, Pair<DownloadHandler.Download?, DownloadHandler.Download?>>>(emptyMap())

    // Audio / Video
    override val downloads: StateFlow<Map<String, Pair<DownloadHandler.Download?, DownloadHandler.Download?>>>
        get() = _downloads
    private val _downloadTask = MutableStateFlow<Map<String, Int>>(emptyMap())
    override val downloadTask: StateFlow<Map<String, Int>> get() = _downloadTask
    val downloadingVideoIds = MutableStateFlow<MutableSet<String>>(mutableSetOf())

    /** pending_download as last read (videoId → reason), so the collector writes only what changes. */
    private val pendingRows = MutableStateFlow<Map<String, Int>>(emptyMap())

    private var stoppedRowsChecked = false

    /** DownloadManager answers only on the thread it was made on, which is the main one. */
    private fun onManager(action: DownloadManager.() -> Unit) {
        coroutineScope.launch(Dispatchers.Main) { downloadManager.action() }
    }

    /** The manager starts out held: elsewhere the service lets it go, here whoever has the Wi-Fi does. */
    override suspend fun setDownloadsAllowed(allowed: Boolean) {
        if (!inProcess) return
        withContext(Dispatchers.Main) {
            if (allowed) {
                downloadManager.resumeDownloads()
            } else {
                downloadManager.pauseDownloads()
                // The caller lets go of the Wi-Fi next: a download still ending would go on without it.
                withTimeoutOrNull(STOP_WAIT_MS) { while (!downloadManager.isIdle) delay(STOP_POLL_MS) }
            }
        }
    }

    private fun addDownload(
        request: DownloadRequest,
        stopReason: Int,
    ) {
        if (inProcess) {
            onManager { addDownload(request, stopReason) }
        } else {
            DownloadService.sendAddDownload(context, MusicDownloadService::class.java, request, stopReason, false)
        }
    }

    private fun setStopReason(
        id: String,
        reason: Int,
    ) {
        if (inProcess) {
            onManager { setStopReason(id, reason) }
        } else {
            DownloadService.sendSetStopReason(context, MusicDownloadService::class.java, id, reason, false)
        }
    }

    private fun removeFromManager(id: String) {
        if (inProcess) {
            onManager { removeDownload(id) }
        } else {
            DownloadService.sendRemoveDownload(context, MusicDownloadService::class.java, id, false)
        }
    }

    /**
     * Use thumbnail to check video or audio. The video stream is fetched only while
     * "play video instead of audio" is on: playback merges it in for nothing else.
     */
    override suspend fun downloadTrack(
        videoId: String,
        title: String,
        thumbnail: String,
    ) = startDownload(videoId, title, thumbnail, honourPause = true)

    /**
     * [honourPause] is false for Retry: a song the user retries starts even while Pause all holds others.
     * A Pause all pressed since [pausesSince] (the start of this call, or of the Retry it is part of)
     * holds it all the same. [videoFailed] (Retry) sends the video again whatever the settings say now:
     * it was asked for once, and Media3 holds it failed.
     */
    private suspend fun startDownload(
        videoId: String,
        title: String,
        thumbnail: String,
        honourPause: Boolean,
        pausesSince: Int = pauseCount,
        videoFailed: Boolean = false,
    ) {
        // Every download path ends here, so this is where a broadcast already known to be live
        // is turned away. One not known yet is refused when its stream resolves.
        if (songRepository.getSongById(videoId).lastOrNull()?.isLive == true) {
            Logger.i("Download", "$videoId is a live stream, not downloading")
            songRepository.updateDownloadState(videoId, DownloadState.STATE_NOT_DOWNLOADED)
            return
        }
        var isVideo = videoFailed
        if (!isVideo && dataStoreManager.watchVideoInsteadOfPlayingAudio.first() == DataStoreManager.Values.TRUE) {
            val request =
                ImageRequest
                    .Builder(context)
                    .data(thumbnail)
                    .diskCachePolicy(CachePolicy.ENABLED)
                    .build()
            // The app's own loader: its OkHttp carries the proxy, Secure DNS and "Downloaded music only".
            val imageResult = SingletonImageLoader.get(context).execute(request)
            if (imageResult.image?.height != imageResult.image?.width && imageResult.image != null) {
                isVideo = true
            }
        }
        // While Pause all holds, a new download is added stopped and waits for Resume with the rest.
        // A Pause all pressed while this was being prepared (the thumbnail above can take a while) holds
        // it too, Retry or not: it is not in _downloads yet, so Pause all itself cannot reach it.
        val paused =
            pauseCount != pausesSince ||
                (honourPause && songRepository.getPendingDownloads(PendingDownloadEntity.PAUSED).isNotEmpty())
        val stopReason = if (paused) STOP_REASON_PAUSED else Download.STOP_REASON_NONE
        if (paused) {
            songRepository.setPendingDownload(videoId, PendingDownloadEntity.PAUSED, title, thumbnail)
        } else if (videoId in pendingRows.value) {
            // Asked for again: it is no longer waiting for Retry.
            songRepository.clearPendingDownload(videoId)
        }
        val downloadRequest =
            DownloadRequest
                .Builder(videoId, videoId.toUri())
                .setData(title.toByteArray())
                .setCustomCacheKey(videoId)
                .build()
        addDownload(downloadRequest, stopReason)
        if (isVideo) {
            val id = MERGING_DATA_TYPE.VIDEO + videoId
            val downloadRequestVideo =
                DownloadRequest
                    .Builder(id, id.toUri())
                    .setData("Video $title".toByteArray())
                    .setCustomCacheKey(id)
                    .build()
            addDownload(downloadRequestVideo, stopReason)
        }
    }

    /**
     * Stops every download that has not finished with a stop reason of its own, so Media3 keeps what
     * it has and the stop survives a restart. Not DownloadManager.pauseDownloads(): the service
     * resumes that one by itself (MusicDownloadService.onDownloadsPausedChanged).
     */
    override suspend fun pauseAll() {
        pauseCount++
        val running = setOf(Download.STATE_QUEUED, Download.STATE_DOWNLOADING, Download.STATE_RESTARTING)
        _downloads.value
            .filterValues { (audio, video) -> audio?.state in running || video?.state in running }
            .keys
            .forEach { videoId ->
                listOf(videoId, MERGING_DATA_TYPE.VIDEO + videoId).forEach { id ->
                    // A stop reason for an id Media3 does not have is ignored.
                    setStopReason(id, STOP_REASON_PAUSED)
                }
                songRepository.setPendingDownload(videoId, PendingDownloadEntity.PAUSED)
            }
    }

    // Resume and Retry run in the downloads' own scope, waited for by the caller: a screen closed
    // meanwhile (its scope cancelled) must not stop them between clearing a row and starting its song.
    override suspend fun resumeAll() = coroutineScope.launch { resumeRows() }.join()

    override suspend fun retryFailed(videoIds: Set<String>?) = coroutineScope.launch { retryRows(videoIds) }.join()

    override suspend fun cancelFailed(videoIds: Set<String>) =
        coroutineScope
            .launch {
                failedRows(videoIds).forEach { row ->
                    // Sound there already: only the video failed, and the song stays downloaded.
                    if (_downloads.value[row.videoId]?.first?.state != Download.STATE_COMPLETED) removeFromManager(row.videoId)
                    removeFromManager(MERGING_DATA_TYPE.VIDEO + row.videoId)
                    songRepository.clearPendingDownload(row.videoId)
                }
            }.join()

    private suspend fun failedRows(videoIds: Set<String>?) =
        songRepository.getPendingDownloads(PendingDownloadEntity.FAILED).filter { videoIds == null || it.videoId in videoIds }

    private suspend fun resumeRows() {
        val paused = songRepository.getPendingDownloads(PendingDownloadEntity.PAUSED)
        // Media3 first, the rows after: a process that dies in between leaves rows for downloads that
        // run, which their completion clears, rather than stopped downloads with no row to resume.
        val restart =
            paused.filter { row ->
                val held = row.videoId in _downloads.value
                if (held) {
                    listOf(row.videoId, MERGING_DATA_TYPE.VIDEO + row.videoId).forEach { id ->
                        setStopReason(id, Download.STOP_REASON_NONE)
                    }
                }
                !held
            }
        // Only the rows read above: a Pause all still writing its rows must not lose one written meanwhile.
        paused.forEach { songRepository.clearPendingDownload(it.videoId) }
        // Media3 no longer has these (removed meanwhile): ask for them afresh.
        restart.forEach { row -> downloadTrack(row.videoId, row.title, row.thumbnail.orEmpty()) }
    }

    /** Pause all presses so far: a Retry still going through its rows when one comes in pauses the rest. */
    @Volatile
    private var pauseCount = 0

    /** Adding a failed download again restarts it in Media3, from the bytes it kept. */
    private suspend fun retryRows(videoIds: Set<String>?) {
        val failed = failedRows(videoIds)
        val pausesBefore = pauseCount
        // Row by row, only those read: a failure recorded meanwhile keeps its row. One left FAILED in
        // Media3 by a process that dies midway gets its row back from the collector.
        failed.forEach { row ->
            songRepository.clearPendingDownload(row.videoId)
            startDownload(
                row.videoId,
                row.title,
                row.thumbnail.orEmpty(),
                honourPause = false,
                pausesSince = pausesBefore,
                videoFailed = _downloads.value[row.videoId]?.second?.state == DownloadHandler.STATE_FAILED,
            )
        }
    }

    override fun removeDownload(videoId: String) {
        removeFromManager(videoId)
        removeFromManager(MERGING_DATA_TYPE.VIDEO + videoId)
        coroutineScope.launch { songRepository.clearPendingDownload(videoId) }
    }

    override fun removeAllDownloads() {
        coroutineScope.launch { songRepository.clearPendingDownloads() }
        _downloads.value = emptyMap()
        _downloadTask.value = emptyMap()
        downloadingVideoIds.value = mutableSetOf()
        downloadManager.removeAllDownloads()
    }

    init {
        coroutineScope.launch {
            songRepository.getPendingDownloads().collect { rows -> pendingRows.value = rows.associate { it.videoId to it.reason } }
        }
        coroutineScope.launch {
            var previousIds = emptySet<String>()
            downloads.collect { download ->
                // A song that left the map was removed (onDownloadRemoved, removeAllDownloads).
                // Written here rather than in the listener so it lands after any older snapshot
                // that still listed the song as downloaded.
                (previousIds - download.keys).forEach { videoId ->
                    _downloadTask.update { it + (videoId to DownloadState.STATE_NOT_DOWNLOADED) }
                    downloadingVideoIds.update {
                        it.apply {
                            remove(videoId)
                        }
                    }
                    songRepository.updateDownloadState(videoId, DownloadState.STATE_NOT_DOWNLOADED)
                    if (videoId in pendingRows.value) songRepository.clearPendingDownload(videoId)
                }
                previousIds = download.keys.toSet()
                // Once, on the first full list: a download Pause all stopped whose row is gone (the process
                // died inside resumeAll before Media3 heard of it) gets its row back, so Resume can reach it.
                if (!stoppedRowsChecked && download.isNotEmpty()) {
                    stoppedRowsChecked = true
                    // From the table itself: pendingRows may not have been read yet this early.
                    val rows = songRepository.getPendingDownloads().first().map { row -> row.videoId }.toSet()
                    download.forEach { (videoId, parts) ->
                        // Only Pause all gives a download a stop reason in this app, so STOPPED is always its.
                        val stopped = listOfNotNull(parts.first, parts.second).any { it.state == Download.STATE_STOPPED }
                        if (stopped && videoId !in rows) songRepository.setPendingDownload(videoId, PendingDownloadEntity.PAUSED)
                    }
                }
                download.forEach {
                    val videoId = it.key
                    val audio = it.value.first?.state
                    val video = it.value.second?.state
                    val combineState =
                        if (audio == Download.STATE_REMOVING || video == Download.STATE_REMOVING) {
                            // A removal reports REMOVING before the files go. The pairs below
                            // would read it as downloading and write that over the
                            // NOT_DOWNLOADED the caller has just set.
                            DownloadState.STATE_NOT_DOWNLOADED
                        } else if (audio == Download.STATE_STOPPED || video == Download.STATE_STOPPED) {
                            // Paused by Pause all: waiting, with the bytes Media3 kept.
                            DownloadState.STATE_PREPARING
                        } else {
                            when (audio to video) {
                                Download.STATE_COMPLETED to Download.STATE_COMPLETED -> DownloadState.STATE_DOWNLOADED
                                Download.STATE_FAILED to Download.STATE_FAILED -> DownloadState.STATE_NOT_DOWNLOADED
                                Download.STATE_QUEUED to Download.STATE_QUEUED -> DownloadState.STATE_PREPARING
                                Download.STATE_COMPLETED to null -> DownloadState.STATE_DOWNLOADED
                                Download.STATE_FAILED to null -> DownloadState.STATE_NOT_DOWNLOADED
                                Download.STATE_QUEUED to null -> DownloadState.STATE_PREPARING
                                null to Download.STATE_COMPLETED -> DownloadState.STATE_DOWNLOADING
                                null to Download.STATE_QUEUED -> DownloadState.STATE_PREPARING
                                null to Download.STATE_FAILED -> DownloadState.STATE_NOT_DOWNLOADED
                                else -> DownloadState.STATE_DOWNLOADING
                            }
                        }
                    _downloadTask.update {
                        it.toMutableMap().apply {
                            set(videoId, combineState)
                        }
                    }
                    // Failed downloads wait for Retry in pending_download; a finished one leaves it.
                    val pendingReason = pendingRows.value[videoId]
                    val failed = audio == Download.STATE_FAILED || video == Download.STATE_FAILED
                    // Judged on the parts, not combineState: audio done with its video failed reads as
                    // downloading there, yet nothing is left running and only Retry can finish it.
                    val settled = audio !in UNSETTLED_STATES && video !in UNSETTLED_STATES
                    if (combineState == DownloadState.STATE_DOWNLOADED && pendingReason != null) {
                        songRepository.clearPendingDownload(videoId)
                    } else if (failed && settled && pendingReason != PendingDownloadEntity.FAILED) {
                        // Also over a PAUSED row: with nothing left running it is no longer paused (a part
                        // that failed before Pause all stays failed through Resume), and only Retry helps.
                        songRepository.setPendingDownload(videoId, PendingDownloadEntity.FAILED)
                    }
                    when (combineState) {
                        DownloadState.STATE_DOWNLOADED -> {
                            downloadingVideoIds.update {
                                it.apply {
                                    remove(videoId)
                                }
                            }
                            songRepository.updateDownloadState(videoId, DownloadState.STATE_DOWNLOADED)
                        }
                        DownloadState.STATE_DOWNLOADING -> {
                            downloadingVideoIds.update {
                                it.apply {
                                    add(videoId)
                                }
                            }
                            songRepository.updateDownloadState(videoId, DownloadState.STATE_DOWNLOADING)
                        }
                        DownloadState.STATE_NOT_DOWNLOADED -> {
                            downloadingVideoIds.update {
                                it.apply {
                                    remove(videoId)
                                }
                            }
                            songRepository.updateDownloadState(videoId, DownloadState.STATE_NOT_DOWNLOADED)
                        }
                        DownloadState.STATE_PREPARING -> {
                            songRepository.updateDownloadState(videoId, DownloadState.STATE_PREPARING)
                        }
                    }
                }
            }
        }

        // Pair Audio and Video
        val result = mutableMapOf<String, Pair<DownloadHandler.Download?, DownloadHandler.Download?>>()
        val cursor = downloadManager.downloadIndex.getDownloads()
        while (cursor.moveToNext()) {
            val id = cursor.download.request.id
            val isVideo = id.contains(MERGING_DATA_TYPE.VIDEO)
            val songId =
                if (id.contains(MERGING_DATA_TYPE.VIDEO)) {
                    id.removePrefix(MERGING_DATA_TYPE.VIDEO)
                } else {
                    id
                }
            result[songId] =
                if (isVideo) {
                    result[songId]?.copy(second = DownloadHandler.Download(cursor.download.state))
                        ?: Pair(null, DownloadHandler.Download(cursor.download.state))
                } else {
                    result[songId]?.copy(first = DownloadHandler.Download(cursor.download.state))
                        ?: Pair(DownloadHandler.Download(cursor.download.state), null)
                }
        }
        _downloads.value = result
        downloadManager.addListener(
            object : DownloadManager.Listener {
                override fun onDownloadChanged(
                    downloadManager: DownloadManager,
                    download: Download,
                    finalException: Exception?,
                ) {
                    download.request.id.let { id ->
                        var isVideo = false
                        val songId =
                            if (id.contains(MERGING_DATA_TYPE.VIDEO)) {
                                isVideo = true
                                id.removePrefix(MERGING_DATA_TYPE.VIDEO)
                            } else {
                                id
                            }
                        _downloads.update { map ->
                            map.toMutableMap().apply {
                                val current = map.getOrDefault(songId, null)
                                if (isVideo) {
                                    set(
                                        songId,
                                        current?.copy(second = DownloadHandler.Download(download.state))
                                            ?: Pair(null, DownloadHandler.Download(download.state)),
                                    )
                                } else {
                                    set(
                                        songId,
                                        current?.copy(first = DownloadHandler.Download(download.state))
                                            ?: Pair(DownloadHandler.Download(download.state), null),
                                    )
                                }
                            }
                        }
                        // The song's stored state is written by the collector alone. A write of
                        // its own here, on a coroutine of its own, could land after a removal had
                        // already reset the song, and nothing would correct it once the song left
                        // the map.
                        when (download.state) {
                            Download.STATE_COMPLETED -> {
                                playerCache.removeResource(id)
                            }

                            else -> {
                            }
                        }
                    }
                }

                // Without this a removed track stayed in the map at REMOVING for good, and the
                // collector above rewrote its song's row on every later emission. Once both
                // tracks are gone the song leaves the map, which the collector reads as removed.
                override fun onDownloadRemoved(
                    downloadManager: DownloadManager,
                    download: Download,
                ) {
                    val id = download.request.id
                    val isVideo = id.contains(MERGING_DATA_TYPE.VIDEO)
                    val songId = if (isVideo) id.removePrefix(MERGING_DATA_TYPE.VIDEO) else id
                    _downloads.update { map ->
                        val current = map[songId] ?: return@update map
                        val remaining = if (isVideo) current.copy(second = null) else current.copy(first = null)
                        if (remaining.first == null && remaining.second == null) {
                            map - songId
                        } else {
                            map + (songId to remaining)
                        }
                    }
                }
            },
        )
    }
}

/** The stop reason Pause all sets on a download; any value but STOP_REASON_NONE keeps it stopped. */
private const val STOP_REASON_PAUSED = 1

/** How long the running downloads get to end once they are held (the watch), and how often that is looked at. */
private const val STOP_WAIT_MS = 5_000L
private const val STOP_POLL_MS = 50L

/** Download states with work still to come (or a removal under way), so not yet a failure to retry. */
private val UNSETTLED_STATES =
    setOf(
        Download.STATE_QUEUED,
        Download.STATE_DOWNLOADING,
        Download.STATE_RESTARTING,
        Download.STATE_STOPPED,
        Download.STATE_REMOVING,
    )
