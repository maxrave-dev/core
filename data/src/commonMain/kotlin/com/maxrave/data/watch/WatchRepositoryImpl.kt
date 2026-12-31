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
import com.maxrave.data.db.SyncDao
import com.maxrave.data.db.datasource.LocalDataSource
import com.maxrave.data.extension.getFullDataFromDB
import com.maxrave.data.librarysync.ON
import com.maxrave.data.librarysync.SyncApplier
import com.maxrave.data.librarysync.SyncChangeRecorder
import com.maxrave.data.librarysync.SyncKind
import com.maxrave.data.librarysync.millisToWall
import com.maxrave.data.librarysync.nowMillis
import com.maxrave.data.librarysync.storedMillisToDateTime
import com.maxrave.data.librarysync.syncJson
import com.maxrave.data.librarysync.toRef
import com.maxrave.data.loginsync.LoginSyncStore
import com.maxrave.data.loginsync.loginSyncJson
import com.maxrave.domain.data.entities.WatchDeviceEntity
import com.maxrave.domain.data.entities.WatchItemEntity
import com.maxrave.domain.data.entities.WatchItemKind
import com.maxrave.domain.data.entities.analytics.PlaybackEventEntity
import com.maxrave.domain.data.entities.watchItemKey
import com.maxrave.domain.data.model.loginsync.LoginSyncService
import com.maxrave.domain.data.model.watch.WatchPeer
import com.maxrave.domain.data.model.watch.WatchPick
import com.maxrave.domain.manager.DataStoreManager
import com.maxrave.domain.manager.DataStoreManager.Values.TRUE
import com.maxrave.domain.manager.WatchInbox
import com.maxrave.domain.manager.WatchPaths
import com.maxrave.domain.manager.WatchTransport
import com.maxrave.domain.repository.AlbumRepository
import com.maxrave.domain.repository.PlaylistRepository
import com.maxrave.domain.repository.SongRepository
import com.maxrave.domain.repository.WatchRepository
import com.maxrave.domain.utils.isLive
import com.maxrave.domain.utils.toSongEntity
import com.maxrave.logger.Logger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.lastOrNull
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

private const val TAG = "Watch"
private const val HOUR_MS = 3_600_000L

/** A playlist on YouTube is read again after this long, the most played songs once a day. */
private const val PLAYLIST_REFRESH_MS = 6 * HOUR_MS
private const val SMART_REFRESH_MS = 24 * HOUR_MS

internal class WatchRepositoryImpl(
    private val transport: WatchTransport?,
    private val localDataSource: LocalDataSource,
    private val syncDao: SyncDao,
    private val syncRecorder: SyncChangeRecorder,
    private val loginStore: LoginSyncStore,
    private val dataStore: DataStoreManager,
    private val songRepository: SongRepository,
    private val playlistRepository: PlaylistRepository,
    private val albumRepository: AlbumRepository,
    private val versionName: String,
) : WatchRepository,
    WatchInbox {
    /** One state is read and left at a time, so an older one never lands on a newer one. */
    private val publishing = Mutex()

    /** A row is read, changed and written back by one caller at a time: single songs all share theirs. */
    private val editing = Mutex()

    override val available: Boolean = transport != null

    // shortcut: one watch, the one that synced last; two watches would share its list and its page
    override val watch: Flow<WatchDeviceEntity?> = localDataSource.getWatchDeviceAsFlow().flowOn(Dispatchers.IO)

    override val peers: Flow<List<WatchPeer>> = transport?.peers ?: emptyFlow()

    override val items: Flow<List<WatchItemEntity>> = localDataSource.getWatchItemsAsFlow().flowOn(Dispatchers.IO)

    override suspend fun add(picks: List<WatchPick>) =
        withContext(Dispatchers.IO) {
            editing.withLock {
                picks.forEach { pick ->
                    val row = row(pick)
                    localDataSource.insertWatchItem(
                        row.copy(
                            shown = true,
                            download = true,
                            changedAt = maxOf(nowMillis(), row.changedAt + 1),
                            tracks =
                                when {
                                    pick.kind != WatchItemKind.SONGS -> row.tracks
                                    row.download -> (row.tracks + pick.tracks).distinct()
                                    // The songs before were taken off the watch: only the new ones go there.
                                    else -> pick.tracks
                                },
                        ),
                    )
                }
            }
            sync()
        }

    override suspend fun setShown(
        pick: WatchPick,
        shown: Boolean,
    ) = withContext(Dispatchers.IO) {
        val key = watchItemKey(pick.kind, pick.sourceId)
        editing.withLock {
            if (localDataSource.getWatchItem(key) == null) {
                localDataSource.insertWatchItem(row(pick).copy(shown = shown))
            } else {
                localDataSource.updateWatchItemShown(key, shown)
            }
        }
        sync()
    }

    override suspend fun setDownload(
        itemKey: String,
        download: Boolean,
    ) = withContext(Dispatchers.IO) {
        localDataSource.updateWatchItemDownload(itemKey, download, nowMillis())
        sync()
    }

    override suspend fun setOrder(itemKeys: List<String>) =
        withContext(Dispatchers.IO) {
            localDataSource.orderWatchItems(itemKeys)
            sync()
        }

    override suspend fun setSmartDownloads(
        enabled: Boolean,
        count: Int,
    ) = withContext(Dispatchers.IO) {
        editing.withLock {
            val row = row(WatchPick(WatchItemKind.SMART, count.toString(), title = "Smart downloads"))
            localDataSource.insertWatchItem(
                row.copy(
                    sourceId = count.toString(),
                    shown = enabled,
                    download = enabled,
                    changedAt = maxOf(nowMillis(), row.changedAt + 1),
                    // Chosen again right away: the count may have changed.
                    tracksAt = 0,
                ),
            )
        }
        sync()
    }

    override suspend fun clearUpdateError(nodeId: String) =
        withContext(Dispatchers.IO) { localDataSource.updateWatchUpdateError(nodeId, null) }

    /** The stored row of [pick], or a new one at the end of the list, in nobody's Library yet. */
    private suspend fun row(pick: WatchPick): WatchItemEntity {
        val key = watchItemKey(pick.kind, pick.sourceId)
        return localDataSource.getWatchItem(key) ?: WatchItemEntity(
            itemKey = key,
            kind = pick.kind.name,
            sourceId = pick.sourceId,
            // The songs picked one by one share a row, so it is not called after any of them.
            title = if (pick.kind == WatchItemKind.SONGS) "Songs" else pick.title,
            subtitle = pick.subtitle.takeIf { pick.kind != WatchItemKind.SONGS },
            thumbnail = pick.thumbnail,
            position = (localDataSource.getWatchItems().maxOfOrNull { it.position } ?: -1) + 1,
            shown = false,
            download = false,
            changedAt = 0,
            tracks = pick.tracks,
            tracksAt = 0,
            readyCount = 0,
            readyBytes = 0,
        )
    }

    override suspend fun sync() {
        if (transport == null) return
        withContext(Dispatchers.IO) {
            try {
                if (localDataSource.getWatchDevice() == null) return@withContext
                // What this phone knows goes out at once; YouTube is asked afterwards, and may not answer.
                editing.withLock { lookUpAll(network = false) }
                publish()
                if (lookUpAll(network = true)) publish()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // The next round sends the same again.
                Logger.e(TAG, "Sending to the watch failed", e)
            }
        }
    }

    /**
     * Looks up what is in this phone's library, or with [network] what is on YouTube. The first pass runs while
     * no row is being edited; the second takes its time, and touches only rows nobody else writes songs to.
     * True when something was found to have changed.
     */
    private suspend fun lookUpAll(network: Boolean): Boolean {
        var changed = false
        localDataSource.getWatchItems().filter { (it.shown || it.download) && it.isOnYouTube == network }.forEach { listed ->
            try {
                // As it is by now: YouTube may have taken a while over the ones before.
                val item = localDataSource.getWatchItem(listed.itemKey) ?: return@forEach
                val found = lookUp(item)?.let { it.copy(tracks = withoutLive(it.tracks)) }
                if (found == null) {
                    localDataSource.deleteWatchItem(item.itemKey)
                    changed = true
                } else if (found != item) {
                    localDataSource.updateWatchItemTracks(found)
                    changed = true
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Logger.e(TAG, "Looking up ${listed.kind} failed", e)
            }
        }
        return changed
    }

    /** [item] as the library has it now: itself when nothing is new or known, null when it is gone. */
    private suspend fun lookUp(item: WatchItemEntity): WatchItemEntity? {
        val now = nowMillis()
        return when (item.itemKind) {
            WatchItemKind.FAVORITES -> {
                val songs = getFullDataFromDB { limit, offset -> localDataSource.getLikedSongs(limit, offset) }
                item.copy(tracks = songs.map { it.videoId }, thumbnail = songs.firstOrNull()?.thumbnails)
            }

            WatchItemKind.LOCAL -> {
                val playlist = localDataSource.getLocalPlaylist(item.sourceId.toLong()) ?: return null
                val tracks = localDataSource.getAllPlaylistPairSongByPosition(playlist.id).map { it.songId }
                item.copy(title = playlist.title, thumbnail = playlist.thumbnail ?: thumbnailOf(tracks), tracks = tracks)
            }

            WatchItemKind.YOUTUBE -> {
                if (item.tracks.isNotEmpty() && now - item.tracksAt < PLAYLIST_REFRESH_MS) return item
                val browse = playlistRepository.getFullPlaylistData(item.sourceId, "").lastOrNull()?.data ?: return item
                if (browse.tracks.isEmpty()) return item
                // A page did not load: the watch would delete the songs that are missing. The list there is stays.
                if (!browse.complete && item.tracks.isNotEmpty()) return item
                browse.tracks.forEach { track ->
                    localDataSource.insertSong(track.toSongEntity().copy(inLibrary = Config.REMOVED_SONG_DATE_TIME))
                }
                item.copy(
                    title = browse.title,
                    thumbnail = browse.thumbnails.lastOrNull()?.url ?: item.thumbnail,
                    tracks = browse.tracks.map { it.videoId },
                    // Half a list is better than none the first time, and is looked up again the next.
                    tracksAt = if (browse.complete) now else 0,
                )
            }

            WatchItemKind.ALBUM -> {
                if (item.tracks.isNotEmpty()) return item
                val browse = albumRepository.getAlbumData(item.sourceId).lastOrNull()?.data ?: return item
                if (browse.tracks.isEmpty()) return item
                val cover = browse.thumbnails?.lastOrNull()?.url ?: item.thumbnail
                browse.tracks.forEach { track ->
                    val song = track.toSongEntity()
                    localDataSource.insertSong(
                        song.copy(
                            inLibrary = Config.REMOVED_SONG_DATE_TIME,
                            albumId = song.albumId ?: item.sourceId,
                            albumName = song.albumName ?: browse.title,
                            thumbnails = song.thumbnails ?: cover,
                        ),
                    )
                }
                item.copy(
                    title = browse.title,
                    subtitle = browse.artists.joinToString { it.name },
                    thumbnail = cover,
                    tracks = browse.tracks.map { it.videoId },
                    tracksAt = now,
                )
            }

            WatchItemKind.SONGS -> item.copy(thumbnail = thumbnailOf(item.tracks))

            WatchItemKind.SMART -> {
                if (now - item.tracksAt < SMART_REFRESH_MS) return item
                val tracks = songRepository.getMostPlayedLately(item.sourceId.toInt())
                item.copy(tracks = tracks, thumbnail = thumbnailOf(tracks), tracksAt = now)
            }

            null -> item
        }
    }

    /** Only YouTube knows what is in it. */
    private val WatchItemEntity.isOnYouTube: Boolean
        get() = itemKind == WatchItemKind.YOUTUBE || itemKind == WatchItemKind.ALBUM

    /** A live broadcast cannot be downloaded, and would keep its playlist from ever being complete. */
    private suspend fun withoutLive(tracks: List<String>): List<String> {
        val live = localDataSource.getSongByListVideoIdFull(tracks).filter { it.isLive }.map { it.videoId }.toSet()
        return if (live.isEmpty()) tracks else tracks - live
    }

    private suspend fun thumbnailOf(tracks: List<String>): String? = tracks.firstOrNull()?.let { localDataSource.getSong(it) }?.thumbnails

    /** A cover the user picked for a playlist is a file on this phone, which the watch cannot open. */
    private suspend fun coverOf(item: WatchItemEntity): String? =
        item.thumbnail?.takeIf { it.startsWith("http") } ?: thumbnailOf(item.tracks)

    private suspend fun publish() =
        publishing.withLock {
            transport?.publish(WatchPaths.PHONE_STATE, syncJson.encodeToString(state()))
        }

    private suspend fun state(): PhoneStateWire {
        // The hidden ones too: the watch may hold a download of one that this phone has not heard of yet.
        val items = localDataSource.getWatchItems()
        // Sorted, so an unchanged library makes the same bytes and nothing is sent.
        val songs = localDataSource.getSongByListVideoIdFull(items.filter { it.shown || it.download }.flatMap { it.tracks }).sortedBy { it.videoId }
        return PhoneStateWire(
            version = versionName,
            account = dataStore.accountKey(),
            tracking = dataStore.localTrackingEnabled.first() == TRUE,
            items = items.map { it.copy(thumbnail = coverOf(it)).toWire() },
            songs = songs.map { it.toRef() },
            liked = songs.filter { it.liked }.map { it.videoId },
            taken = localDataSource.getWatchDevice()?.takenChanges.orEmpty(),
        )
    }

    override suspend fun received(
        nodeId: String,
        path: String,
        payload: String,
    ) = withContext(Dispatchers.IO) { handle(nodeId, path, payload) }

    private suspend fun handle(
        nodeId: String,
        path: String,
        payload: String,
    ) {
        when (path) {
            WatchPaths.WATCH_STATE -> {
                if (takeOver(nodeId, syncJson.decodeFromString(payload))) sync()
            }

            WatchPaths.HELLO -> {
                sync()
            }

            WatchPaths.ACCOUNT_REQUEST -> {
                // The watch takes only the account this phone last said it is on.
                publish()
                val bundle = loginStore.bundle(setOf(LoginSyncService.YOUTUBE))
                // Only the account in use: the watch has no way to switch.
                val youtube = bundle.youtube?.let { login -> login.copy(accounts = login.accounts.filter { it.isUsed }) }
                if (dataStore.accountKey() != null) {
                    transport?.send(WatchPaths.ACCOUNT, loginSyncJson.encodeToString(bundle.copy(youtube = youtube)), nodeId)
                    Logger.i("Auth", "YouTube: sign-in handed to the watch")
                }
            }

            else -> {
                Logger.w(TAG, "Nothing to do with $path")
            }
        }
    }

    /** Takes over what the watch did. True when it needs an answer: something was new, or it was never seen before. */
    private suspend fun takeOver(
        nodeId: String,
        state: WatchStateWire,
    ): Boolean {
        val known = localDataSource.getWatchDevice(nodeId)
        val fresh = state.changes.filter { it.id !in known?.takenChanges.orEmpty() }.sortedBy { it.at }
        var changed = known == null || fresh.isNotEmpty()

        SyncApplier(syncDao, localDataSource).applyRefs(state.refs)
        val tracking = dataStore.localTrackingEnabled.first() == TRUE
        val events = state.events.associateBy { it.syncId }
        fresh.forEach { change ->
            when (change.entity) {
                // Written as a star given here, so a computer paired with this phone hears of it too.
                SyncKind.SONG_LIKE -> {
                    val on = change.value == ON
                    val song = localDataSource.getSong(change.key)
                    // Starred again on this phone after the watch took the star away: the newer one stands.
                    val outdated = !on && song?.favoriteAt?.let { it > change.at.millisToWall() } == true
                    if (song != null && song.liked != on && !outdated) localDataSource.updateLiked(if (on) 1 else 0, change.key)
                }

                SyncKind.HISTORY -> {
                    val event = events[change.key]
                    // Read for each play, as the history may be cleared while a long list comes in.
                    val clearedAt = dataStore.getString(HISTORY_CLEARED_KEY).first()?.toLongOrNull() ?: 0
                    if (tracking && change.at > clearedAt && event != null && syncDao.eventCount(event.syncId) == 0) {
                        syncDao.insertEventWithArtists(
                            PlaybackEventEntity(
                                timestamp = event.timestamp.storedMillisToDateTime(),
                                videoId = event.videoId,
                                albumBrowseId = event.albumBrowseId,
                                durationSecond = event.durationSecond,
                                listenedSecond = event.listenedSecond,
                                syncId = event.syncId,
                                deviceId = event.device,
                            ),
                            event.artists,
                        )
                        syncRecorder.play(event.syncId)
                    }
                }
            }
        }

        state.items.forEach { progress ->
            if (localDataSource.takeOverWatchItemDownload(progress.key, progress.download, progress.changedAt)) changed = true
            localDataSource.updateWatchItemProgress(progress.key, progress.readyCount, progress.readyBytes)
        }

        localDataSource.insertWatchDevice(
            WatchDeviceEntity(
                nodeId = nodeId,
                deviceId = state.deviceId,
                name = state.name,
                versionName = state.version,
                abi = state.abi,
                totalBytes = state.totalBytes,
                freeBytes = state.freeBytes,
                musicBytes = state.musicBytes,
                songCount = state.songCount,
                downloading = state.downloading,
                lastSyncAt = nowMillis(),
                takenChanges = state.changes.map { it.id },
                updateError = state.updateError,
            ),
        )
        Logger.i(TAG, "Watch ${state.version}: ${state.songCount} songs, ${fresh.size} new changes")
        return changed
    }
}
