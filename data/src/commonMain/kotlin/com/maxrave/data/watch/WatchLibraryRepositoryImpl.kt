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

package com.maxrave.data.watch

import com.maxrave.common.Config
import com.maxrave.common.QUALITY
import com.maxrave.data.db.SyncDao
import com.maxrave.data.db.datasource.LocalDataSource
import com.maxrave.data.librarysync.EventWire
import com.maxrave.data.librarysync.ON
import com.maxrave.data.librarysync.SyncApplier
import com.maxrave.data.librarysync.SyncApplying
import com.maxrave.data.librarysync.SyncKind
import com.maxrave.data.librarysync.SyncPrefs
import com.maxrave.data.librarysync.SyncRefs
import com.maxrave.data.librarysync.nowMillis
import com.maxrave.data.librarysync.syncJson
import com.maxrave.data.librarysync.toRef
import com.maxrave.data.librarysync.toStoredMillis
import com.maxrave.data.librarysync.toWire
import com.maxrave.data.loginsync.LoginBundle
import com.maxrave.data.loginsync.LoginSyncStore
import com.maxrave.data.loginsync.loginSyncJson
import com.maxrave.domain.data.entities.DownloadState
import com.maxrave.domain.data.entities.SongEntity
import com.maxrave.domain.data.entities.WatchItemEntity
import com.maxrave.domain.data.entities.WatchItemKind
import com.maxrave.domain.manager.DataStoreManager
import com.maxrave.domain.manager.DataStoreManager.Values.TRUE
import com.maxrave.domain.manager.WatchHost
import com.maxrave.domain.manager.WatchInbox
import com.maxrave.domain.manager.WatchPaths
import com.maxrave.domain.manager.WatchTransport
import com.maxrave.domain.mediaservice.handler.DownloadHandler
import com.maxrave.domain.repository.CacheRepository
import com.maxrave.domain.repository.WatchLibraryRepository
import com.maxrave.domain.utils.isLive
import com.maxrave.domain.utils.isVersionBehind
import com.maxrave.logger.Logger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.IO
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

private const val TAG = "Watch"

/** This device's own notes, each a single value in the settings file. */
private const val PHONE_VERSION_KEY = "watch_phone_version"

/** [accountKey] of the account on the phone, empty when it is signed out. */
private const val PHONE_ACCOUNT_KEY = "watch_phone_account"
private const val UPDATE_ERROR_KEY = "watch_update_error"

private const val DOWNLOAD_POLL_MS = 2_000L
private const val REMOVE_WAIT_MS = 10_000L

/** The phone hears about a running download this often, in polls. */
private const val POLLS_PER_REPORT = 8

/** Stars and plays sent at once; the rest follow once the phone has taken these. */
private const val CHANGES_PER_STATE = 500

internal class WatchLibraryRepositoryImpl(
    private val transport: WatchTransport?,
    private val host: WatchHost,
    private val localDataSource: LocalDataSource,
    private val syncDao: SyncDao,
    private val syncPrefs: SyncPrefs,
    private val loginStore: LoginSyncStore,
    private val dataStore: DataStoreManager,
    private val downloadHandler: DownloadHandler,
    private val cacheRepository: CacheRepository,
    private val versionName: String,
) : WatchLibraryRepository,
    WatchInbox {
    /** What the phone says is taken over one word at a time: it arrives in the background while the app asks for it too. */
    private val following = Mutex()

    /** One state is read and left at a time, so an older one never lands on a newer one. */
    private val publishing = Mutex()

    override val items: Flow<List<WatchItemEntity>> = localDataSource.getWatchItemsAsFlow().flowOn(Dispatchers.IO)

    override val locked: Flow<Boolean> =
        dataStore.getString(PHONE_VERSION_KEY).map { isVersionBehind(versionName, it.orEmpty()) }.distinctUntilChanged()

    override val pendingChanges: Flow<Int> = syncDao.pendingCount().flowOn(Dispatchers.IO)

    override fun songs(itemKey: String): Flow<List<SongEntity>> =
        withDownloadState(
            combine(items, syncDao.pendingCount()) { list, _ ->
                val item = list.firstOrNull { it.itemKey == itemKey }
                if (item?.itemKind == WatchItemKind.FAVORITES) withStarsFromHere(item.tracks) else item?.tracks.orEmpty()
            },
        )

    /** Favorites with the stars given and taken on this watch, which the phone may not hear of for days. */
    private suspend fun withStarsFromHere(favorites: List<String>): List<String> {
        val stars = syncDao.pending(Int.MAX_VALUE).filter { it.entity == SyncKind.SONG_LIKE }
        val given = stars.filter { it.value == ON }.map { it.entityKey }.reversed()
        return given + (favorites - stars.map { it.entityKey }.toSet())
    }

    override fun downloadedSongs(): Flow<List<SongEntity>> =
        withDownloadState(items.map { list -> list.filter { it.download }.flatMap { it.tracks }.distinct() })
            .map { songs -> songs.filter { it.downloadState == DownloadState.STATE_DOWNLOADED } }

    /** The songs of [ids] in that order, again whenever one of them finishes downloading or is removed. */
    @OptIn(ExperimentalCoroutinesApi::class)
    private fun withDownloadState(ids: Flow<List<String>>): Flow<List<SongEntity>> =
        ids
            .distinctUntilChanged()
            .flatMapLatest { wanted ->
                localDataSource.getDownloadedVideoIdListFromListVideoIdAsFlow(wanted).distinctUntilChanged().map {
                    val songs = localDataSource.getSongByListVideoIdFull(wanted).associateBy { it.videoId }
                    wanted.mapNotNull { songs[it] }
                }
            }.flowOn(Dispatchers.IO)

    override suspend fun refresh() =
        withContext(Dispatchers.IO) {
            // The phone's last word may have come while this app could not read it.
            following.withLock { transport?.latest(WatchPaths.PHONE_STATE)?.let { follow(syncJson.decodeFromString(it)) } }
            transport?.send(WatchPaths.HELLO)
            publish()
        }

    override suspend fun setDownload(
        itemKey: String,
        download: Boolean,
    ) = withContext(Dispatchers.IO) {
        localDataSource.updateWatchItemDownload(itemKey, download, nowMillis())
        afterChange()
    }

    override suspend fun removeAllDownloads() =
        withContext(Dispatchers.IO) {
            val now = nowMillis()
            localDataSource.getWatchItems().filter { it.download }.forEach { localDataSource.updateWatchItemDownload(it.itemKey, false, now) }
            afterChange()
        }

    private suspend fun afterChange() {
        cleanDownloads()
        if (hasMissingDownloads()) host.scheduleDownloads()
        publish()
    }

    override suspend fun cleanDownloads() {
        withContext(Dispatchers.IO) {
            // Locked, nothing here changes; the new version does it when it takes over.
            if (locked.first()) return@withContext
            val wanted = wanted().toSet()
            val gone = downloadHandler.downloads.value.keys.filter { it !in wanted }
            gone.forEach { downloadHandler.removeDownload(it) }
            // The free space is read and reported next, so the files have to be gone by then.
            if (gone.isNotEmpty()) {
                withTimeoutOrNull(REMOVE_WAIT_MS) { downloadHandler.downloads.first { left -> gone.none { it in left } } }
            }
        }
    }

    private suspend fun wanted(): List<String> =
        localDataSource
            .getWatchItems()
            .filter { it.download }
            .flatMap { it.tracks }
            .distinct()

    private suspend fun missing(): List<SongEntity> {
        val wanted = wanted()
        val songs = localDataSource.getSongByListVideoIdFull(wanted).associateBy { it.videoId }
        return wanted
            .mapNotNull { songs[it] }
            .filter { !it.isLive && downloadHandler.downloads.value[it.videoId]?.first?.state != DownloadHandler.STATE_COMPLETED }
    }

    override suspend fun hasMissingDownloads(): Boolean = withContext(Dispatchers.IO) { !locked.first() && missing().isNotEmpty() }

    override suspend fun downloadMissing(): Boolean =
        withContext(Dispatchers.IO) {
            val songs = missing()
            if (songs.isEmpty()) return@withContext true
            Logger.i(TAG, "Downloading ${songs.size} songs")
            try {
                downloadHandler.setDownloadsAllowed(true)
                songs.forEach { downloadHandler.downloadTrack(it.videoId, it.title, it.thumbnails.orEmpty()) }
                var polls = 0
                // Looked at only after a wait: one that failed last time still says so until it has been asked again.
                do {
                    delay(DOWNLOAD_POLL_MS)
                    // What was taken off the list before it had started is only found here.
                    cleanDownloads()
                    // The first time right away, so the phone sees that it has begun.
                    if (polls++ % POLLS_PER_REPORT == 0) publish()
                } while (songs.any { !settled(it.videoId) })
            } finally {
                // Also when the Wi-Fi went or the time ran out: nothing may go on through the phone.
                withContext(NonCancellable) {
                    downloadHandler.setDownloadsAllowed(false)
                    publish()
                }
            }
            missing().isEmpty()
        }

    /** Finished, one way or the other, or taken off the list meanwhile. */
    private suspend fun settled(videoId: String): Boolean =
        when (downloadHandler.downloads.value[videoId]?.first?.state) {
            DownloadHandler.STATE_COMPLETED, DownloadHandler.STATE_FAILED -> true
            null -> videoId !in wanted()
            else -> false
        }

    override suspend fun setUpdateError(error: String?) {
        dataStore.putString(UPDATE_ERROR_KEY, error.orEmpty())
        publish()
    }

    override suspend fun publish() {
        val transport = transport ?: return
        try {
            publishing.withLock { transport.publish(WatchPaths.WATCH_STATE, syncJson.encodeToString(state())) }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // The next report carries the same.
            Logger.e(TAG, "Reporting to the phone failed", e)
        }
    }

    /** Everything the phone wants to know, and what it has not taken over yet. */
    private suspend fun state(): WatchStateWire =
        withContext(Dispatchers.IO) {
            val sizes = cacheRepository.getDownloadedSizes()
            val done = downloadHandler.downloads.value.filterValues { it.first?.state == DownloadHandler.STATE_COMPLETED }.keys
            val progress =
                localDataSource.getWatchItems().map { item ->
                    val ready = item.tracks.filter { it in done }
                    val bytes = ready.distinct().sumOf { sizes[it] ?: 0L }
                    if (ready.size != item.readyCount || bytes != item.readyBytes) {
                        localDataSource.updateWatchItemProgress(item.itemKey, ready.size, bytes)
                    }
                    WatchProgressWire(item.itemKey, item.download, item.changedAt, ready.size, bytes)
                }
            val changes = syncDao.pending(CHANGES_PER_STATE).filter { it.entity == SyncKind.SONG_LIKE || it.entity == SyncKind.HISTORY }
            val deviceId = syncPrefs.deviceId()
            val events =
                syncDao.eventsBySyncId(changes.filter { it.entity == SyncKind.HISTORY }.map { it.entityKey }).map { row ->
                    EventWire(
                        syncId = row.syncId!!,
                        timestamp = row.timestamp.toStoredMillis(),
                        videoId = row.videoId,
                        albumBrowseId = row.albumBrowseId,
                        durationSecond = row.durationSecond,
                        listenedSecond = row.listenedSecond,
                        artists = syncDao.eventArtists(row.eventId),
                        device = deviceId,
                    )
                }
            val songIds = changes.filter { it.entity == SyncKind.SONG_LIKE }.map { it.entityKey } + events.map { it.videoId }
            WatchStateWire(
                version = versionName,
                deviceId = deviceId,
                name = host.name,
                abi = host.abi,
                totalBytes = host.totalBytes(),
                freeBytes = host.freeBytes(),
                musicBytes = cacheRepository.getCacheSize(Config.DOWNLOAD_CACHE),
                songCount = wanted().count { it in done },
                downloading = downloadHandler.downloads.value.values.any { it.first?.state == DownloadHandler.STATE_DOWNLOADING },
                items = progress,
                changes = changes.map { it.toWire() },
                events = events,
                refs =
                    SyncRefs(
                        songs = syncDao.songs(songIds.distinct()).map { it.toRef() },
                        albums = syncDao.albums(events.mapNotNull { it.albumBrowseId }.distinct()).map { it.toRef() },
                        artists = syncDao.artists(events.flatMap { it.artists }.distinct()).map { it.toRef() },
                    ),
                updateError = dataStore.getString(UPDATE_ERROR_KEY).first()?.ifEmpty { null },
            )
        }

    override suspend fun received(
        nodeId: String,
        path: String,
        payload: String,
    ) = withContext(Dispatchers.IO) { handle(path, payload) }

    private suspend fun handle(
        path: String,
        payload: String,
    ) {
        when (path) {
            WatchPaths.PHONE_STATE -> {
                following.withLock { follow(syncJson.decodeFromString(payload)) }
                publish()
            }

            WatchPaths.ACCOUNT -> {
                following.withLock { signIn(loginSyncJson.decodeFromString(payload)) }
            }

            else -> {
                Logger.w(TAG, "Nothing to do with $path")
            }
        }
    }

    /** Makes this watch match what the phone says. The same state again changes nothing. */
    private suspend fun follow(state: PhoneStateWire) {
        dataStore.putString(PHONE_VERSION_KEY, state.version)
        dataStore.putString(PHONE_ACCOUNT_KEY, state.account.orEmpty())
        dataStore.setLocalTrackingEnabled(state.tracking)
        // The phone has these: they are done with here.
        state.taken.chunked(CHANGES_PER_STATE).forEach { syncDao.markSent(it, 1) }
        syncDao.pruneSent(nowMillis())

        // Inside SyncApplying nothing written counts as something the user did on this watch.
        withContext(SyncApplying) {
            SyncApplier(syncDao, localDataSource).applyRefs(SyncRefs(songs = state.songs))
            val liked = state.liked.toSet()
            localDataSource.getSongByListVideoIdFull(state.songs.map { it.videoId }).forEach { song ->
                val on = song.videoId in liked
                // A star given or taken here that the phone has not heard of yet stands.
                if (song.liked != on && syncDao.pendingFor(SyncKind.SONG_LIKE, song.videoId) == null) {
                    localDataSource.updateLiked(if (on) 1 else 0, song.videoId)
                }
            }
            localDataSource.followWatchItems(state.items.map { it.toEntity() })
        }
        cleanDownloads()
        if (hasMissingDownloads()) host.scheduleDownloads()

        val mine = dataStore.accountKey()
        if (state.account == null && mine != null) {
            signOut()
        } else if (state.account != null && state.account != mine) {
            transport?.send(WatchPaths.ACCOUNT_REQUEST)
        }
    }

    /** An answer that comes after the phone signed out, or went to another account, is not taken. */
    private suspend fun signIn(bundle: LoginBundle) {
        val account = bundle.youtube?.let { accountKeyOf(it.cookie, it.pageId.orEmpty(), it.authUser) }
        if (account != null && account == dataStore.getString(PHONE_ACCOUNT_KEY).first()) {
            loginStore.restore(bundle)
        } else {
            Logger.i("Auth", "YouTube: not the account the phone is on now, left alone")
        }
    }

    /** The phone signed out. The music stays: it plays without an account. */
    private suspend fun signOut() {
        localDataSource.getGoogleAccounts().forEach { localDataSource.deleteGoogleAccount(it.email) }
        dataStore.putString("AccountName", "")
        dataStore.putString("AccountThumbUrl", "")
        dataStore.setLoggedIn(false)
        dataStore.setCookie("", null)
        Logger.i("Auth", "YouTube: signed out with the phone")
    }

    override suspend fun setUp() {
        if (dataStore.getString(SET_UP_KEY).first() == TRUE) return
        dataStore.setDownloadQuality(QUALITY.items[MEDIUM].toString())
        dataStore.setQuality(QUALITY.items[MEDIUM].toString())
        dataStore.setMaxSongCacheSize(STREAM_CACHE_MB)
        dataStore.setEndlessQueue(false)
        dataStore.setCrossfadeEnabled(false)
        dataStore.setWatchVideoInsteadOfPlayingAudio(false)
        dataStore.setSaveRecentSongAndQueue(true)
        dataStore.setSaveStateOfPlayback(true)
        dataStore.putString(SET_UP_KEY, TRUE)
    }

    private companion object {
        const val SET_UP_KEY = "watch_set_up"
        const val MEDIUM = 1
        const val STREAM_CACHE_MB = 512
    }
}
