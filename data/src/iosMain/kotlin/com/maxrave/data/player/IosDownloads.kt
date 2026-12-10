@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)
package com.maxrave.data.player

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
        backgroundDownloads.connect()
        scope.launch {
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

    override suspend fun downloadTrack(videoId: String, title: String, thumbnail: String) = withContext(Dispatchers.Main.immediate) {
        if (jobs.containsKey(videoId)) return@withContext
        val job = scope.launch(start = CoroutineStart.LAZY) {
            try {
                publish(videoId, DownloadHandler.STATE_DOWNLOADING, DownloadState.STATE_DOWNLOADING)
                val target = audioDownloadPath(videoId)
                fileSystem().createDirectories(target.parent!!)
                // Heard in full already: the player cache holds the same AAC file, so no second download.
                cache.completeFile(videoId)?.let { cached ->
                    withContext(Dispatchers.IO) { fileSystem().copy(cached, target) }
                    downloadVideoIfWanted(videoId, title)
                    publish(videoId, DownloadHandler.STATE_COMPLETED, DownloadState.STATE_DOWNLOADED)
                    return@launch
                }
                val url = withContext(Dispatchers.IO) {
                    streams.getStream(dataStore, videoId, true, false, audioMimeType = "audio/mp4").filterNotNull().firstOrNull()
                } ?: error("No downloadable AAC audio stream")
                download(url, target)
                ensureActive()
                downloadVideoIfWanted(videoId, title)
                publish(videoId, DownloadHandler.STATE_COMPLETED, DownloadState.STATE_DOWNLOADED)
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (error: Exception) {
                publish(videoId, DownloadHandler.STATE_FAILED, DownloadState.STATE_NOT_DOWNLOADED)
            } finally { jobs.remove(videoId) }
        }
        jobs[videoId] = job
        job.start()
        Unit
    }

    /**
     * Android's rule: the video is fetched only while "play video instead of audio" is on, since
     * playback uses it for nothing else, and only for a track YouTube says is a video. A failed video
     * leaves the audio download standing.
     */
    private suspend fun downloadVideoIfWanted(videoId: String, title: String) {
        if (dataStore.watchVideoInsteadOfPlayingAudio.first() != DataStoreManager.TRUE) return
        val type = songs.getSongById(videoId).firstOrNull()?.videoType
        if (MusicVideoType.normalize(type) == null || MusicVideoType.isAudio(type)) return
        if (IosVideoDownloads.localUrl(videoId) != null) return
        try {
            val hls = withContext(Dispatchers.IO) {
                streams.getStream(dataStore, videoId, true, true, muxed = true).filterNotNull().firstOrNull()
            } ?: return
            IosVideoDownloads.start(videoId, title, hls).await()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            com.maxrave.logger.Logger.w("IosDownloads", "$videoId: audio saved, video not: ${error.message}")
        }
    }

    private suspend fun publish(id: String, state: Int, databaseState: Int) {
        mutableDownloads.update { it + (id to (DownloadHandler.Download(state) to null)) }
        mutableTasks.update { it + (id to databaseState) }
        songs.updateDownloadState(id, databaseState)
    }

    private suspend fun download(url: String, target: Path) {
        val staged = target.parent!! / (target.name.removeSuffix(".m4a") + ".part")
        try {
            fetch(url, staged)
            currentCoroutineContext().ensureActive()
            // Back on Main: cancellation/removal cannot interleave with committing the file.
            fileSystem().atomicMove(staged, target)
        } finally {
            fileSystem().delete(staged, mustExist = false)
        }
    }

    /** Through the background session, so a download keeps going while the app is suspended. */
    private suspend fun fetch(url: String, staged: Path) {
        val remote = NSURL.URLWithString(url) ?: throw IllegalArgumentException("Invalid stream URL")
        val videoId = staged.name.removeSuffix(".part")
        val (task, result) = backgroundDownloads.start(videoId, remote, staged)
        try {
            result.await()
        } catch (cancelled: CancellationException) {
            task.cancel()
            throw cancelled
        }
    }

    override fun removeDownload(videoId: String) {
        scope.launch {
            jobs.remove(videoId)?.cancelAndJoin()
            backgroundDownloads.cancel(audioDownloadPath(videoId).name.removeSuffix(".m4a"))
            IosVideoDownloads.remove(videoId)
            withContext(Dispatchers.IO) { fileSystem().delete(audioDownloadPath(videoId), mustExist = false) }
            mutableDownloads.update { it - videoId }
            mutableTasks.update { it + (videoId to DownloadState.STATE_NOT_DOWNLOADED) }
            songs.updateDownloadState(videoId, DownloadState.STATE_NOT_DOWNLOADED)
        }
    }
    override fun removeAllDownloads() { scope.launch { (downloadedIds() + jobs.keys).distinct().forEach(::removeDownload) } }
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

    private val pending = mutableMapOf<String, Pending>()
    private val saved = mutableSetOf<String>()
    var eventsCompletion: (() -> Unit)? = null

    private val session: NSURLSession by lazy {
        val configuration = NSURLSessionConfiguration.backgroundSessionConfigurationWithIdentifier(BACKGROUND_SESSION_IDENTIFIER)
        configuration.sessionSendsLaunchEvents = true
        NSURLSession.sessionWithConfiguration(configuration, this, NSOperationQueue.mainQueue)
    }

    /** Reattaches to tasks a previous launch started; their results then arrive at this delegate. */
    fun connect() {
        session
    }

    fun start(
        key: String,
        url: NSURL,
        staged: Path,
    ): Pair<NSURLSessionDownloadTask, CompletableDeferred<Unit>> {
        val result = CompletableDeferred<Unit>()
        pending[key] = Pending(staged, result)
        val task = session.downloadTaskWithURL(url)
        task.taskDescription = key
        task.resume()
        return task to result
    }

    fun cancel(key: String) {
        session.getAllTasksWithCompletionHandler { tasks ->
            tasks.orEmpty().filterIsInstance<NSURLSessionTask>().filter { it.taskDescription == key }.forEach { it.cancel() }
        }
    }

    @kotlinx.cinterop.ObjCSignatureOverride
    override fun URLSession(
        session: NSURLSession,
        downloadTask: NSURLSessionDownloadTask,
        didFinishDownloadingToURL: NSURL,
    ) {
        val key = downloadTask.taskDescription ?: return
        val status = (downloadTask.response as? NSHTTPURLResponse)?.statusCode ?: 0
        if (status !in 200..299) return
        val downloads = (fileDir() + "/downloads").toPath()
        fileSystem().createDirectories(downloads)
        // iOS deletes the temporary file when this returns, so it is moved here, synchronously.
        val waiting = pending[key]
        val destination = waiting?.staged ?: (downloads / "$key.part")
        val manager = NSFileManager.defaultManager
        manager.removeItemAtPath(destination.toString(), null)
        val path = didFinishDownloadingToURL.path ?: return
        if (!manager.moveItemAtPath(path, destination.toString(), null)) return
        if (waiting == null) {
            // Nobody waits (the app was relaunched for this): commit the download now.
            fileSystem().atomicMove(destination, downloads / "$key.m4a")
        }
        saved += key
    }

    @kotlinx.cinterop.ObjCSignatureOverride
    override fun URLSession(
        session: NSURLSession,
        task: NSURLSessionTask,
        didCompleteWithError: NSError?,
    ) {
        val key = task.taskDescription ?: return
        val ok = saved.remove(key) && didCompleteWithError == null
        val waiting = pending.remove(key) ?: return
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
