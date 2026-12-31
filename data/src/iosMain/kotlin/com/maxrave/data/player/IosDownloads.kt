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

@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class, kotlinx.cinterop.UnsafeNumber::class)
package com.maxrave.data.player

import com.maxrave.ktorext.network.AppNetwork
import com.maxrave.ktorext.network.OfflineOnlyException
import com.maxrave.ktorext.network.answerProxyChallenge
import com.maxrave.ktorext.network.appProxySignature
import com.maxrave.ktorext.network.applyAppProxy
import com.maxrave.common.Config
import com.maxrave.data.io.fileDir
import com.maxrave.data.io.fileSystem
import com.maxrave.domain.data.entities.DownloadState
import com.maxrave.domain.manager.DataStoreManager
import com.maxrave.domain.mediaservice.handler.DownloadHandler
import com.maxrave.domain.repository.CacheRepository
import com.maxrave.domain.repository.SongRepository
import com.maxrave.domain.repository.StreamRepository
import com.maxrave.domain.utils.MusicVideoType
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import okio.ByteString.Companion.encodeUtf8
import okio.ByteString.Companion.decodeBase64
import okio.Path
import okio.Path.Companion.toPath
import platform.Foundation.*
import platform.darwin.NSObject
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import com.maxrave.domain.data.entities.PendingDownloadEntity

internal fun audioDownloadPath(videoId: String): Path =
    (fileDir() + "/downloads").toPath() / (videoId.encodeUtf8().base64Url().trimEnd('=') + ".m4a")

internal class IosDownloads(
    private val dataStore: DataStoreManager,
    private val streams: StreamRepository,
    private val songs: SongRepository,
    private val cache: IosAudioCache,
) : DownloadHandler, CacheRepository {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val jobs = mutableMapOf<String, Job>()
    private val mutableDownloads = MutableStateFlow<Map<String, Pair<DownloadHandler.Download?, DownloadHandler.Download?>>>(emptyMap())
    private val mutableTasks = MutableStateFlow<Map<String, Int>>(emptyMap())
    override val downloads = mutableDownloads.asStateFlow()
    override val downloadTask = mutableTasks.asStateFlow()

    init {
        // A background download can finish after iOS ended the app; its file is committed by the
        // session delegate, so the database learns about it here.
        // A task an earlier launch started and iOS kept running while the app was gone: no job of this
        // launch owns it. It shows as downloading (so Pause all is offered), and its end is recorded
        // here: saved, or under Retry when it failed (one through the relay always does).
        backgroundDownloads.onOrphanDone = { key, saved ->
            scope.launch {
                val videoId = key.decodeBase64()?.utf8() ?: return@launch
                if (jobs.containsKey(videoId)) return@launch
                if (saved) {
                    songs.clearPendingDownload(videoId)
                    publish(videoId, DownloadHandler.STATE_COMPLETED, DownloadState.STATE_DOWNLOADED)
                    return@launch
                }
                if (songs.getSongById(videoId).firstOrNull()?.downloadState == DownloadState.STATE_DOWNLOADED) return@launch
                songs.setPendingDownload(videoId, PendingDownloadEntity.FAILED)
                publish(videoId, DownloadHandler.STATE_FAILED, DownloadState.STATE_NOT_DOWNLOADED)
            }
        }
        backgroundDownloads.connect()
        // The same for a video download, whose audio is saved already: Retry then fetches the video.
        IosVideoDownloads.onOrphanDone = { videoId, saved ->
            scope.launch {
                if (jobs.containsKey(videoId)) return@launch
                if (saved) {
                    songs.clearPendingDownload(videoId)
                    publish(videoId, DownloadHandler.STATE_COMPLETED, DownloadState.STATE_DOWNLOADED)
                } else {
                    songs.setPendingDownload(videoId, PendingDownloadEntity.FAILED)
                    publish(videoId, DownloadHandler.STATE_FAILED, DownloadState.STATE_DOWNLOADED)
                }
            }
        }
        IosVideoDownloads.connect()
        scope.launch {
            val audioRunning = backgroundDownloads.orphanKeys().mapNotNull { it.decodeBase64()?.utf8() }
            val videoRunning = IosVideoDownloads.orphanIds()
            val running = (audioRunning + videoRunning).distinct()
            running.filterNot { jobs.containsKey(it) }.forEach { videoId ->
                if (videoId in audioRunning) {
                    publish(videoId, DownloadHandler.STATE_DOWNLOADING, DownloadState.STATE_DOWNLOADING)
                } else {
                    // Only its video is left, its audio is saved: shown as downloading, still downloaded.
                    showDownloadingAudioSaved(videoId)
                }
            }
            // Downloading when the app last quit, with no task left running for it: it waits for Resume
            // (a song still marked downloading is skipped by the playlist update). Saved audio stays.
            songs.getDownloadingSongs().first().orEmpty().map { it.videoId }
                .filterNot { it in running || jobs.containsKey(it) }
                .forEach { videoId ->
                    songs.setPendingDownload(videoId, PendingDownloadEntity.PAUSED)
                    val audioSaved = fileSystem().exists(audioDownloadPath(videoId))
                    publish(
                        videoId,
                        DownloadHandler.STATE_STOPPED,
                        if (audioSaved) DownloadState.STATE_DOWNLOADED else DownloadState.STATE_NOT_DOWNLOADED,
                    )
                }
        }
        scope.launch {
            // Handed to Resume or Retry but not started when the app last quit: paused again.
            songs.getPendingDownloads(PendingDownloadEntity.QUEUED).forEach {
                songs.setPendingDownload(it.videoId, PendingDownloadEntity.PAUSED, it.title, it.thumbnail)
            }
            downloadedIds().forEach { id ->
                if (songs.getSongById(id).firstOrNull()?.downloadState != DownloadState.STATE_DOWNLOADED) {
                    songs.updateDownloadState(id, DownloadState.STATE_DOWNLOADED)
                }
            }
            // A backup restored from another device brings its download marks but not its files
            // (Android keeps downloads in its player cache, not as .m4a). A mark with no file shows the
            // song as downloaded, fails offline, and makes auto download skip it, so it comes off.
            songs.getDownloadedSongs().firstOrNull().orEmpty()
                .filter { it.videoId !in jobs && !fileSystem().exists(audioDownloadPath(it.videoId)) }
                .forEach { songs.updateDownloadState(it.videoId, DownloadState.STATE_NOT_DOWNLOADED) }
        }
    }

    override suspend fun downloadTrack(videoId: String, title: String, thumbnail: String) =
        startDownload(videoId, title, thumbnail, honourPause = true)

    /** [honourPause] is false for Retry: a song the user retries starts even while Pause all holds others. */
    private suspend fun startDownload(
        videoId: String,
        title: String,
        thumbnail: String,
        honourPause: Boolean,
        // Retry of a song whose audio is saved: what failed was its video, fetched again whatever the
        // video setting says now (it was asked for once, as on Android).
        videoFailed: Boolean = false,
    ) = withContext(Dispatchers.Main.immediate) {
        // Read before the check below: between the check and registering the job nothing may suspend, or
        // two callers (a playlist update and a tap) could both start the same song on the same .part file.
        val pausing = honourPause && songs.getPendingDownloads(PendingDownloadEntity.PAUSED).isNotEmpty()
        if (jobs.containsKey(videoId)) return@withContext
        // While Pause all holds, a new download waits with the rest until Resume.
        if (pausing) {
            songs.setPendingDownload(videoId, PendingDownloadEntity.PAUSED, title, thumbnail)
            publish(videoId, DownloadHandler.STATE_STOPPED, DownloadState.STATE_NOT_DOWNLOADED)
            return@withContext
        }
        val job = scope.launch(start = CoroutineStart.LAZY) {
            try {
                // Asked for again: no longer waiting for Retry.
                songs.clearPendingDownload(videoId)
                val target = audioDownloadPath(videoId)
                fileSystem().createDirectories(target.parent!!)
                // The audio is already saved (Retry after only the video failed): fetch what is missing.
                // Shown as downloading, but the song stays downloaded meanwhile, so "Downloaded music
                // only" still plays its audio.
                if (fileSystem().exists(target)) {
                    showDownloadingAudioSaved(videoId)
                    downloadVideoIfWanted(videoId, title, thumbnail, force = videoFailed)
                    publish(videoId, DownloadHandler.STATE_COMPLETED, DownloadState.STATE_DOWNLOADED)
                    return@launch
                }
                publish(videoId, DownloadHandler.STATE_DOWNLOADING, DownloadState.STATE_DOWNLOADING)
                // Heard in full already: the player cache holds the same AAC file, so no second download.
                // Through a staged file like a download: a copy cut short (a full disk) must never sit at
                // the target, which Retry takes as a finished audio file.
                cache.completeFile(videoId)?.let { cached ->
                    withContext(Dispatchers.IO) {
                        val staged = stagedPathFor(target)
                        try {
                            fileSystem().copy(cached, staged)
                            fileSystem().atomicMove(staged, target)
                        } finally {
                            fileSystem().delete(staged, mustExist = false)
                        }
                    }
                    // The audio is saved: playable as downloaded while any video is fetched.
                    showDownloadingAudioSaved(videoId)
                    downloadVideoIfWanted(videoId, title, thumbnail)
                    publish(videoId, DownloadHandler.STATE_COMPLETED, DownloadState.STATE_DOWNLOADED)
                    return@launch
                }
                val url = withContext(Dispatchers.IO) {
                    streams.getStream(dataStore, videoId, true, false, audioMimeType = "audio/mp4").filterNotNull().firstOrNull()
                } ?: error("No downloadable AAC audio stream")
                download(url, target)
                ensureActive()
                showDownloadingAudioSaved(videoId)
                downloadVideoIfWanted(videoId, title, thumbnail)
                publish(videoId, DownloadHandler.STATE_COMPLETED, DownloadState.STATE_DOWNLOADED)
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (error: Exception) {
                publish(videoId, DownloadHandler.STATE_FAILED, DownloadState.STATE_NOT_DOWNLOADED)
                songs.setPendingDownload(videoId, PendingDownloadEntity.FAILED, title, thumbnail)
            } finally { jobs.remove(videoId) }
        }
        jobs[videoId] = job
        // Shown as running before the job first suspends: whoever reads downloadTask once this returns
        // (the background refresh, waiting for what it set off) must already see it.
        mutableDownloads.update { it + (videoId to (DownloadHandler.Download(DownloadHandler.STATE_DOWNLOADING) to null)) }
        mutableTasks.update { it + (videoId to DownloadState.STATE_DOWNLOADING) }
        job.start()
        Unit
    }

    /**
     * Android's rule: the video is fetched only while "play video instead of audio" is on, since
     * playback uses it for nothing else, and only for a track YouTube says is a video. A failed video
     * leaves the audio download standing and waits for Retry, which then fetches only the video.
     */
    private suspend fun downloadVideoIfWanted(videoId: String, title: String, thumbnail: String, force: Boolean = false) {
        if (!force && dataStore.watchVideoInsteadOfPlayingAudio.first() != DataStoreManager.TRUE) return
        val type = songs.getSongById(videoId).firstOrNull()?.videoType
        if (MusicVideoType.normalize(type) == null || MusicVideoType.isAudio(type)) return
        if (IosVideoDownloads.localUrl(videoId) != null) return
        try {
            val hls = withContext(Dispatchers.IO) {
                streams.getStream(dataStore, videoId, true, true, muxed = true).filterNotNull().firstOrNull()
            } ?: error("No HLS stream for the video")
            // Through IosStreamRelay while a proxy or Secure DNS is set. The download runs in the system's
            // download service, which then reaches the relay inside this app: one that iOS suspends
            // mid-way fails, and Retry starts it again.
            val source = IosStreamRelay.wrap(hls)
            val quality = dataStore.videoDownloadQuality.first()
            // Checked right before the task opens its own connection, outside every gate of the app:
            // "Downloaded music only" may have come on while the link was resolved.
            if (AppNetwork.current.offlineOnly) throw OfflineOnlyException(NSURL.URLWithString(hls)?.host.orEmpty())
            IosVideoDownloads.start(videoId, title, source, quality).await()
        } catch (cancelled: CancellationException) {
            // Pause all or removal: the system's download service would carry on without this.
            IosVideoDownloads.cancel(videoId)
            throw cancelled
        } catch (error: Exception) {
            com.maxrave.logger.Logger.w("IosDownloads", "$videoId: audio saved, video not: ${error.message}")
            songs.setPendingDownload(videoId, PendingDownloadEntity.FAILED, title, thumbnail)
        }
    }

    /**
     * A song whose audio is saved and whose video is being fetched: the list shows it downloading (Pause
     * all, the background refresh), the database keeps it downloaded, so "Downloaded music only" plays it.
     */
    private suspend fun showDownloadingAudioSaved(id: String) {
        mutableDownloads.update { it + (id to (DownloadHandler.Download(DownloadHandler.STATE_DOWNLOADING) to null)) }
        mutableTasks.update { it + (id to DownloadState.STATE_DOWNLOADING) }
        songs.updateDownloadState(id, DownloadState.STATE_DOWNLOADED)
    }

    private suspend fun publish(id: String, state: Int, databaseState: Int) {
        mutableDownloads.update { it + (id to (DownloadHandler.Download(state) to null)) }
        mutableTasks.update { it + (id to databaseState) }
        songs.updateDownloadState(id, databaseState)
    }

    /**
     * A staging file of its own for every attempt: a cancelled task's last callback can still arrive
     * after Resume started the next one, and must not write over (or delete) that one's file.
     */
    private fun stagedPathFor(target: Path): Path = target.parent!! / (target.name.removeSuffix(".m4a") + "." + NSUUID().UUIDString + ".part")

    private suspend fun download(url: String, target: Path) {
        val staged = stagedPathFor(target)
        try {
            fetch(url, staged, target.name.removeSuffix(".m4a"))
            currentCoroutineContext().ensureActive()
            // Back on Main: cancellation/removal cannot interleave with committing the file.
            fileSystem().atomicMove(staged, target)
        } finally {
            fileSystem().delete(staged, mustExist = false)
        }
    }

    /** Through the background session, so a download keeps going while the app is suspended. */
    private suspend fun fetch(url: String, staged: Path, fileKey: String) {
        // A background session transfers in a system process, which the app's Secure DNS (a privacy
        // context of this process) does not reach. While it is on, the transfer goes through the in-app
        // relay, which resolves in this process; like a video download through the relay, it then needs
        // the app alive, and one iOS suspends midway waits for Retry.
        val source = if (AppNetwork.current.dohUrl != null) IosStreamRelay.wrap(url) else url
        val remote = NSURL.URLWithString(source) ?: throw IllegalArgumentException("Invalid stream URL")
        // "Downloaded music only" may have come on since the link was resolved: a background task
        // opens its own connection, outside every gate of the app.
        if (AppNetwork.current.offlineOnly) throw OfflineOnlyException(remote.host.orEmpty())
        val (task, result) = backgroundDownloads.start(fileKey, remote, staged)
        try {
            result.await()
        } catch (cancelled: CancellationException) {
            task.cancel()
            // Marks the attempt dead for a callback already on its way (see didFinishDownloadingToURL).
            result.cancel()
            throw cancelled
        }
    }

    /** Pause all presses so far: a Resume or Retry still going through its rows when one comes in pauses the rest. */
    private var pauseCount = 0

    /** Stops every running download; the part fetched so far is dropped, and Resume starts it over. */
    override suspend fun pauseAll() =
        withContext(Dispatchers.Main.immediate) {
            pauseCount++
            jobs.entries.toList().forEach { (videoId, job) ->
                songs.setPendingDownload(videoId, PendingDownloadEntity.PAUSED)
                if (jobs[videoId] === job) jobs.remove(videoId)
                job.cancelAndJoin()
                // It may have finished while the row above was written: then it stays downloaded. Told by
                // the job's own last state, not the database, which already reads downloaded while a
                // song whose audio is saved fetches its video.
                if (mutableDownloads.value[videoId]?.first?.state == DownloadHandler.STATE_COMPLETED) {
                    songs.clearPendingDownload(videoId)
                    return@forEach
                }
                backgroundDownloads.cancel(audioDownloadPath(videoId).name.removeSuffix(".m4a"))
                // Paused during its video, the audio is saved already: it stays downloaded (and playable
                // with "Downloaded music only"), and Resume fetches the video.
                val audioSaved = fileSystem().exists(audioDownloadPath(videoId))
                publish(
                    videoId,
                    DownloadHandler.STATE_STOPPED,
                    if (audioSaved) DownloadState.STATE_DOWNLOADED else DownloadState.STATE_NOT_DOWNLOADED,
                )
            }
            // Started by an earlier launch and still running in the background session: no job of this
            // launch owns them, so they are stopped here.
            backgroundDownloads.cancelOrphans().forEach { key ->
                val videoId = key.decodeBase64()?.utf8() ?: return@forEach
                if (songs.getSongById(videoId).firstOrNull()?.downloadState == DownloadState.STATE_DOWNLOADED) return@forEach
                songs.setPendingDownload(videoId, PendingDownloadEntity.PAUSED)
                publish(videoId, DownloadHandler.STATE_STOPPED, DownloadState.STATE_NOT_DOWNLOADED)
            }
            // The same for a video an earlier launch left running: its audio stays, and Resume fetches the video.
            IosVideoDownloads.cancelOrphans().forEach { videoId ->
                if (jobs.containsKey(videoId)) return@forEach
                songs.setPendingDownload(videoId, PendingDownloadEntity.PAUSED)
                // Shown as downloading since the start; its audio is saved, so it is downloaded again.
                publish(videoId, DownloadHandler.STATE_STOPPED, DownloadState.STATE_DOWNLOADED)
            }
            // Still waiting in a Resume or Retry: paused with the rest (that loop skips a row no longer QUEUED).
            songs.getPendingDownloads(PendingDownloadEntity.QUEUED).forEach {
                songs.setPendingDownload(it.videoId, PendingDownloadEntity.PAUSED, it.title, it.thumbnail)
            }
        }

    override suspend fun resumeAll() = requeue(PendingDownloadEntity.PAUSED)

    override suspend fun retryFailed(videoIds: Set<String>?) = requeue(PendingDownloadEntity.FAILED, videoIds)

    override suspend fun cancelFailed(videoIds: Set<String>) =
        scope.launch {
            songs.getPendingDownloads(PendingDownloadEntity.FAILED).filter { it.videoId in videoIds }.forEach { row ->
                // Audio saved: only the video failed, and the song stays downloaded.
                if (fileSystem().exists(audioDownloadPath(row.videoId))) {
                    songs.clearPendingDownload(row.videoId)
                } else {
                    removeDownload(row.videoId)
                }
            }
        }.join()

    /**
     * Resume and Retry. The rows become QUEUED and each leaves as its song starts (downloadTrack clears
     * it), so a song not yet handed over when the app quits stays on the list: the next start pauses it.
     */
    // In the downloads' own scope, waited for by the caller: a screen closed meanwhile (its scope
    // cancelled) must not leave rows marked QUEUED that nothing hands over any more.
    private suspend fun requeue(reason: Int, only: Set<String>? = null) = scope.launch { requeueRows(reason, only) }.join()

    private suspend fun requeueRows(reason: Int, only: Set<String>?) = withContext(Dispatchers.Main.immediate) {
        val pausesBefore = pauseCount
        val rows = songs.getPendingDownloads(reason).filter { only == null || it.videoId in only }
        rows.forEach { songs.setPendingDownload(it.videoId, PendingDownloadEntity.QUEUED, it.title, it.thumbnail) }
        rows.forEach { row ->
            // Pause all came in while this ran (maybe before every row above was written): what it has
            // not started waits with the rest.
            if (pauseCount != pausesBefore) {
                if (songs.getPendingDownloads(PendingDownloadEntity.QUEUED).any { it.videoId == row.videoId }) {
                    songs.setPendingDownload(row.videoId, PendingDownloadEntity.PAUSED, row.title, row.thumbnail)
                }
                return@forEach
            }
            // Only while still waiting: a song removed meanwhile (its row gone) or paused again by Pause
            // all (its row back to PAUSED) is not started from this old list.
            if (songs.getPendingDownloads(PendingDownloadEntity.QUEUED).none { it.videoId == row.videoId }) return@forEach
            startDownload(
                row.videoId,
                row.title,
                row.thumbnail.orEmpty(),
                honourPause = reason != PendingDownloadEntity.FAILED,
                // Audio saved: what is left is its video, whether it failed or was paused midway (a paused
                // Retry of a failed video included), so it is fetched whatever the video setting says now.
                videoFailed = fileSystem().exists(audioDownloadPath(row.videoId)),
            )
            // Already running, so downloadTrack left it alone: the row goes too.
            if (songs.getPendingDownloads(PendingDownloadEntity.QUEUED).any { it.videoId == row.videoId }) {
                songs.clearPendingDownload(row.videoId)
            }
        }
    }

    override fun removeDownload(videoId: String) {
        scope.launch {
            songs.clearPendingDownload(videoId)
            jobs.remove(videoId)?.cancelAndJoin()
            backgroundDownloads.cancel(audioDownloadPath(videoId).name.removeSuffix(".m4a"))
            IosVideoDownloads.remove(videoId)
            withContext(Dispatchers.IO) { fileSystem().delete(audioDownloadPath(videoId), mustExist = false) }
            mutableDownloads.update { it - videoId }
            mutableTasks.update { it + (videoId to DownloadState.STATE_NOT_DOWNLOADED) }
            songs.updateDownloadState(videoId, DownloadState.STATE_NOT_DOWNLOADED)
        }
    }
    override fun removeAllDownloads() {
        scope.launch {
            songs.clearPendingDownloads()
            (downloadedIds() + jobs.keys).distinct().forEach(::removeDownload)
        }
    }
    private suspend fun downloadedIds(): List<String> = withContext(Dispatchers.IO) {
        fileSystem().listOrNull((fileDir() + "/downloads").toPath()).orEmpty()
            .filter { it.name.endsWith(".m4a") }
            .mapNotNull { it.name.removeSuffix(".m4a").decodeBase64()?.utf8() }
    }

    /** Songs whose whole audio sits in the player cache, as Android's player cache answers. */
    override suspend fun getFullyCachedSongIds(): List<String> = withContext(Dispatchers.IO) { cache.cachedIds() }
    override suspend fun getAllCacheKeys(cacheName: String): List<String> =
        when (cacheName) {
            Config.DOWNLOAD_CACHE -> downloadedIds()
            Config.PLAYER_CACHE -> getFullyCachedSongIds()
            else -> emptyList()
        }
    override suspend fun getCacheSize(cacheName: String): Long = withContext(Dispatchers.IO) {
        when (cacheName) {
            Config.DOWNLOAD_CACHE -> downloadedIds().sumOf { fileSystem().metadataOrNull(audioDownloadPath(it))?.size ?: 0L }
            Config.PLAYER_CACHE -> cache.size()
            else -> 0L
        }
    }
    override fun clearCache(cacheName: String) {
        when (cacheName) {
            Config.DOWNLOAD_CACHE -> removeAllDownloads()
            Config.PLAYER_CACHE -> cache.clear()
        }
    }
    override suspend fun removeCachedSong(videoId: String) = cache.remove(videoId)
}

internal val backgroundDownloads: BackgroundDownloadSession by lazy { BackgroundDownloadSession() }

/**
 * From the app delegate's `application(_:handleEventsForBackgroundURLSession:completionHandler:)`:
 * recreates the session so its delegate receives the finished tasks, then lets iOS know.
 */
fun handleBackgroundDownloadEvents(
    identifier: String,
    completion: () -> Unit,
) {
    if (identifier != BACKGROUND_SESSION_IDENTIFIER) {
        completion()
        return
    }
    backgroundDownloads.eventsCompletion = completion
    backgroundDownloads.connect()
}

// Top level, not in a companion: Kotlin/Native allows no fields in the companion of an ObjC subclass.
private const val BACKGROUND_SESSION_IDENTIFIER = "com.maxrave.simpmusic.downloads"

/**
 * One background NSURLSession for every audio download. Tasks are named by the download file's key, so
 * a task that finishes after iOS relaunched the app (no coroutine waiting any more) still lands its file
 * in the right place. Every callback arrives on the main queue.
 */
internal class BackgroundDownloadSession :
    NSObject(),
    NSURLSessionDownloadDelegateProtocol {
    private class Pending(
        val staged: Path,
        val result: CompletableDeferred<Unit>,
    )

    // Keyed by the task's own description, "<file key>|<uuid>", not by the song: a cancelled task's
    // last callback can arrive after Resume started a new task for the same song, and must not
    // complete (or fail) that one.
    private val pending = mutableMapOf<String, Pending>()
    private val saved = mutableSetOf<String>()

    private fun fileKeyOf(description: String): String = description.substringBefore('|')
    var eventsCompletion: (() -> Unit)? = null

    // Tasks an earlier launch started that ended with nobody waiting (file key, saved or not), kept until
    // [onOrphanDone] is set: iOS can deliver them before the downloads handler exists.
    private val doneOrphans = mutableListOf<Pair<String, Boolean>>()
    var onOrphanDone: ((String, Boolean) -> Unit)? = null
        set(value) {
            field = value
            if (value != null) doneOrphans.toList().also { doneOrphans.clear() }.forEach { (key, saved) -> value(key, saved) }
        }

    /** The file keys of the tasks an earlier launch started that still run: no job of this launch shows them. */
    suspend fun orphanKeys(): List<String> =
        listOfNotNull(current, retiring).flatMap { session ->
            suspendCancellableCoroutine<List<Any?>> { continuation ->
                session.getAllTasksWithCompletionHandler { continuation.resume(it.orEmpty()) }
            }.filterIsInstance<NSURLSessionTask>()
                .mapNotNull { it.taskDescription?.takeIf { description -> description !in pending }?.let(::fileKeyOf) }
        }.distinct()

    // A background session takes its proxy when it is made, and only one session may exist per
    // identifier. When the proxy saved in Settings changes, the old session is asked to finish its
    // tasks and go (retiring), and the next download waits for that before a new one is made.
    private var current: NSURLSession? = null
    private var currentProxy = ""
    private var retiring: NSURLSession? = null
    private var retired: CompletableDeferred<Unit>? = null

    private fun session(): NSURLSession {
        current?.let { return it }
        val configuration = NSURLSessionConfiguration.backgroundSessionConfigurationWithIdentifier(BACKGROUND_SESSION_IDENTIFIER)
        configuration.sessionSendsLaunchEvents = true
        configuration.applyAppProxy()
        currentProxy = appProxySignature()
        return NSURLSession.sessionWithConfiguration(configuration, this, NSOperationQueue.mainQueue).also { current = it }
    }

    /** Reattaches to tasks a previous launch started; their results then arrive at this delegate. */
    fun connect() {
        if (retiring == null) session()
    }

    /** The session for a new download, made again first when the proxy has changed since. */
    private suspend fun sessionForNewTask(): NSURLSession {
        retired?.await()
        val existing = current
        if (existing == null || currentProxy == appProxySignature()) return session()
        val done = CompletableDeferred<Unit>()
        retired = done
        retiring = existing
        current = null
        existing.finishTasksAndInvalidate()
        // Cleared by the invalidation callback, not here: a caller cancelled while it waits must not
        // forget the old session (cancel() still reaches its tasks) or open a new one beside it.
        done.await()
        return session()
    }

    suspend fun start(
        key: String,
        url: NSURL,
        staged: Path,
    ): Pair<NSURLSessionDownloadTask, CompletableDeferred<Unit>> {
        val session = sessionForNewTask()
        // Checked again after the wait for a retiring session, which can be long.
        if (AppNetwork.current.offlineOnly) throw OfflineOnlyException(url.host.orEmpty())
        val result = CompletableDeferred<Unit>()
        val description = key + "|" + NSUUID().UUIDString
        pending[description] = Pending(staged, result)
        val task = session.downloadTaskWithURL(url)
        task.taskDescription = description
        task.resume()
        return task to result
    }

    /**
     * Cancels the tasks for [key] that exist now, and any a previous launch left behind. The task list
     * arrives later, by which time Resume may have started a new task for the same song: that one is
     * spared.
     */
    fun cancel(key: String) {
        val doomed = pending.keys.filter { fileKeyOf(it) == key }.toSet()
        listOfNotNull(current, retiring).forEach { session ->
            session.getAllTasksWithCompletionHandler { tasks ->
                tasks
                    .orEmpty()
                    .filterIsInstance<NSURLSessionTask>()
                    .filter { task ->
                        val description = task.taskDescription ?: return@filter false
                        fileKeyOf(description) == key && (description in doomed || description !in pending)
                    }.forEach { it.cancel() }
            }
        }
    }

    /**
     * Cancels the tasks an earlier launch started (none of this launch's attempts own them) and returns
     * their file keys: Pause all must reach a download iOS kept running while the app was gone.
     */
    suspend fun cancelOrphans(): List<String> {
        val keys = mutableListOf<String>()
        listOfNotNull(current, retiring).forEach { session ->
            val tasks =
                suspendCancellableCoroutine<List<Any?>> { continuation ->
                    session.getAllTasksWithCompletionHandler { continuation.resume(it.orEmpty()) }
                }
            tasks.filterIsInstance<NSURLSessionTask>().forEach { task ->
                val description = task.taskDescription ?: return@forEach
                if (description in pending) return@forEach
                task.cancel()
                keys += fileKeyOf(description)
            }
        }
        return keys.distinct()
    }

    override fun URLSession(
        session: NSURLSession,
        didBecomeInvalidWithError: NSError?,
    ) {
        if (session != retiring) return
        retiring = null
        retired?.complete(Unit)
        retired = null
    }

    override fun URLSession(
        session: NSURLSession,
        task: NSURLSessionTask,
        didReceiveChallenge: NSURLAuthenticationChallenge,
        completionHandler: (NSURLSessionAuthChallengeDisposition, NSURLCredential?) -> Unit,
    ) {
        if (!answerProxyChallenge(didReceiveChallenge, completionHandler)) {
            completionHandler(NSURLSessionAuthChallengePerformDefaultHandling, null)
        }
    }

    @kotlinx.cinterop.ObjCSignatureOverride
    override fun URLSession(
        session: NSURLSession,
        downloadTask: NSURLSessionDownloadTask,
        didFinishDownloadingToURL: NSURL,
    ) {
        val description = downloadTask.taskDescription ?: return
        val key = fileKeyOf(description)
        val status = (downloadTask.response as? NSHTTPURLResponse)?.statusCode ?: 0
        if (status !in 200..299) return
        val downloads = (fileDir() + "/downloads").toPath()
        fileSystem().createDirectories(downloads)
        // iOS deletes the temporary file when this returns, so it is moved here, synchronously.
        val waiting = pending[description]
        // Its download was cancelled (Pause all, removal) after the bytes arrived: nobody will commit
        // them, so they are left for iOS to delete rather than kept in a staging file.
        if (waiting?.result?.isCancelled == true) return
        val destination = waiting?.staged ?: (downloads / "$key.part")
        val manager = NSFileManager.defaultManager
        manager.removeItemAtPath(destination.toString(), null)
        val path = didFinishDownloadingToURL.path ?: return
        if (!manager.moveItemAtPath(path, destination.toString(), null)) return
        if (waiting == null) {
            // Nobody waits (the app was relaunched for this): commit the download now.
            fileSystem().atomicMove(destination, downloads / "$key.m4a")
        }
        saved += description
    }

    @kotlinx.cinterop.ObjCSignatureOverride
    override fun URLSession(
        session: NSURLSession,
        task: NSURLSessionTask,
        didCompleteWithError: NSError?,
    ) {
        val description = task.taskDescription ?: return
        val ok = saved.remove(description) && didCompleteWithError == null
        val waiting = pending.remove(description)
        if (waiting == null) {
            // Cancelled (Pause all, removal) is neither: those already have their state.
            if (ok || didCompleteWithError?.code != NSURLErrorCancelled) {
                val key = fileKeyOf(description)
                onOrphanDone?.invoke(key, ok) ?: doneOrphans.add(key to ok)
            }
            return
        }
        if (ok) {
            waiting.result.complete(Unit)
        } else {
            waiting.result.completeExceptionally(
                IllegalStateException(didCompleteWithError?.localizedDescription ?: "Download failed"),
            )
        }
    }

    override fun URLSessionDidFinishEventsForBackgroundURLSession(session: NSURLSession) {
        eventsCompletion?.invoke()
        eventsCompletion = null
    }
}
