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

package com.maxrave.data.repository

import kotlinx.coroutines.flow.distinctUntilChanged
import com.maxrave.kotlinytmusicscraper.pages.RadioBuilderParser
import com.maxrave.domain.data.model.genre.SongGenre
import com.maxrave.data.genre.SongGenreFetcher
import com.maxrave.data.audioanalysis.AudioAnalysisContributor
import com.maxrave.common.MERGING_DATA_TYPE
import com.maxrave.data.db.datasource.LocalDataSource
import com.maxrave.data.extension.getFullDataFromDB
import com.maxrave.data.librarysync.nowMillis
import com.maxrave.data.mapping.toListTrack
import com.maxrave.data.mapping.toYouTubeComment
import com.maxrave.data.mapping.toYouTubeCommentsPage
import com.maxrave.data.mapping.toSongItemForDownload
import com.maxrave.data.mapping.toWatchEndpoint
import com.maxrave.data.radio.AiArtistFilter
import com.maxrave.data.radio.withoutBlocked
import com.maxrave.data.watch.HISTORY_CLEARED_KEY
import com.maxrave.domain.data.entities.QueueEntity
import com.maxrave.domain.data.entities.DownloadState
import com.maxrave.domain.data.entities.SongEntity
import com.maxrave.domain.data.entities.SongInfoEntity
import com.maxrave.domain.data.entities.analytics.query.SongPlaySample
import com.maxrave.domain.data.model.browse.album.Track
import com.maxrave.domain.data.model.comments.YouTubeComment
import com.maxrave.domain.data.model.comments.YouTubeCommentsPage
import com.maxrave.domain.data.model.download.DownloadProgress
import com.maxrave.domain.data.model.streams.YouTubeWatchEndpoint
import com.maxrave.domain.extension.now
import com.maxrave.domain.manager.DataStoreManager
import com.maxrave.domain.manager.DataStoreManager.Values.TRUE
import com.maxrave.domain.mediaservice.handler.DownloadHandler
import com.maxrave.domain.mediaservice.handler.MediaPlayerHandler
import com.maxrave.domain.repository.BlockedContentRepository
import com.maxrave.domain.repository.SongRepository
import com.maxrave.domain.utils.MusicVideoType
import com.maxrave.domain.utils.Resource
import com.maxrave.domain.utils.YouTubeLikeStatus
import com.maxrave.domain.utils.isLive
import com.maxrave.domain.utils.isEndlessQueueId
import com.maxrave.domain.utils.isRadioQueueId
import com.maxrave.domain.utils.toTrack
import com.maxrave.kotlinytmusicscraper.YouTube
import com.maxrave.kotlinytmusicscraper.models.SongItem
import com.maxrave.kotlinytmusicscraper.models.WatchEndpoint
import com.maxrave.kotlinytmusicscraper.models.response.LikeStatus
import com.maxrave.kotlinytmusicscraper.pages.NextPage
import com.maxrave.kotlinytmusicscraper.parser.getPlaylistContinuation
import com.maxrave.logger.Logger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.lastOrNull
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.minus
import kotlinx.datetime.toInstant
import org.koin.mp.KoinPlatform.getKoin
import kotlin.math.pow
import com.maxrave.ktorext.network.AppNetwork
import com.maxrave.data.network.isOnMeteredNetwork
import com.maxrave.domain.data.entities.PendingDownloadEntity
import kotlin.time.Clock

private const val TAG = "SongRepositoryImpl"
private const val COMMENTS_TAG = "Comments"

internal class SongRepositoryImpl(
    private val dataStoreManager: DataStoreManager,
    private val localDataSource: LocalDataSource,
    private val youTube: YouTube,
    private val aiArtistFilter: AiArtistFilter,
    private val blockedContentRepository: BlockedContentRepository,
    private val genreFetcher: SongGenreFetcher,
    private val audioAnalysisContributor: AudioAnalysisContributor,
) : SongRepository {
    override fun contributeAudioAnalysis(videoId: String) = audioAnalysisContributor.contribute(videoId)

    override fun requestGenres(
        videoId: String,
        stored: List<SongGenre>?,
    ) = genreFetcher.requestFromPlayback(videoId, stored)

    override fun getSongGenres(videoId: String): Flow<List<SongGenre>?> =
        localDataSource.getSongAsFlow(videoId).map { it?.genres }.distinctUntilChanged()

    override suspend fun lookUpGenres(videoId: String): Boolean = genreFetcher.lookUp(videoId) != null

    // One genre seed through the Radio builder's own id builder, so the 13-character `z` rule holds
    // ("RDATG0k0r0n7E", Electro house, is exactly 13 characters).
    override fun genreRadioId(genre: SongGenre): String? = RadioBuilderParser.radioId(listOf("RDAT" + genre.id), emptyList())

    override fun getAllSongs(limit: Int): Flow<List<SongEntity>> =
        flow {
            emit(localDataSource.getAllSongs(limit))
        }.flowOn(Dispatchers.IO)

    override suspend fun setInLibrary(
        videoId: String,
        inLibrary: LocalDateTime,
    ) = withContext(Dispatchers.IO) { localDataSource.setInLibrary(videoId, inLibrary) }

    override fun getSongsByListVideoId(listVideoId: List<String>): Flow<List<SongEntity>> =
        flow {
            // SQLite's `WHERE videoId IN (:list)` does NOT preserve the input list order
            // (it returns rows in table/rowid order). Album tracks, local playlist items,
            // and queue snapshots all rely on caller-defined order, so we restore it here.
            val songs = localDataSource.getSongByListVideoIdFull(listVideoId)
            val byId = songs.associateBy { it.videoId }
            emit(listVideoId.mapNotNull { byId[it] })
        }.flowOn(Dispatchers.IO)

    override fun getDownloadedSongs(): Flow<List<SongEntity>?> =
        flow {
            emit(
                getFullDataFromDB { limit, offset ->
                    localDataSource.getDownloadedSongs(limit, offset)
                },
            )
        }.flowOn(Dispatchers.IO)

    override fun getDownloadingSongs(): Flow<List<SongEntity>?> =
        flow {
            emit(
                getFullDataFromDB { limit, offset ->
                    localDataSource.getDownloadingSongs(limit, offset)
                },
            )
        }.flowOn(Dispatchers.IO)

    override fun getPreparingSongs(): Flow<List<SongEntity>> =
        flow {
            emit(
                getFullDataFromDB { limit, offset ->
                    localDataSource.getPreparingSongs(limit, offset)
                },
            )
        }.flowOn(Dispatchers.IO)

    override fun getDownloadedVideoIdListFromListVideoIdAsFlow(listVideoId: List<String>) =
        localDataSource.getDownloadedVideoIdListFromListVideoIdAsFlow(listVideoId)

    override fun getLikedSongs(): Flow<List<SongEntity>> =
        flow {
            emit(
                getFullDataFromDB { limit, offset ->
                    localDataSource.getLikedSongs(limit, offset)
                },
            )
        }.flowOn(Dispatchers.IO)

    override suspend fun downloadAllLikedSongs(): Int =
        withContext(Dispatchers.IO) {
            val pending =
                getFullDataFromDB { limit, offset ->
                    localDataSource.getLikedSongs(limit, offset)
                }.filter { it.downloadState != DownloadState.STATE_DOWNLOADED }
            Logger.d(TAG, "Auto-download: queueing ${pending.size} liked songs")
            pending.forEach { song ->
                downloadHandler.downloadTrack(song.videoId, song.title, song.thumbnails.orEmpty())
            }
            pending.size
        }

    override fun getPendingDownloads(): Flow<List<PendingDownloadEntity>> = localDataSource.getPendingDownloads()

    override suspend fun getPendingDownloads(reason: Int): List<PendingDownloadEntity> =
        withContext(Dispatchers.IO) { localDataSource.getPendingDownloadsByReason(reason) }

    override fun getFailedDownloads(): Flow<List<Track>> =
        localDataSource
            .getPendingDownloads()
            .map { rows -> rows.filter { it.reason == PendingDownloadEntity.FAILED } }
            .distinctUntilChanged()
            .map { rows ->
                val songs = localDataSource.getSongByListVideoIdFull(rows.map { it.videoId }).associateBy { it.videoId }
                // A song cleared with the listening history has only what its download noted.
                rows.map { row ->
                    val song =
                        songs[row.videoId] ?: SongEntity(
                            videoId = row.videoId,
                            duration = "",
                            durationSeconds = 0,
                            isAvailable = true,
                            isExplicit = false,
                            likeStatus = "",
                            thumbnails = row.thumbnail,
                            title = row.title,
                            videoType = "",
                            category = null,
                            resultType = null,
                        )
                    song.toTrack()
                }
            }.flowOn(Dispatchers.IO)

    override suspend fun setPendingDownload(
        videoId: String,
        reason: Int,
        title: String?,
        thumbnail: String?,
    ) = withContext(Dispatchers.IO) {
        val song = localDataSource.getSong(videoId)
        localDataSource.insertPendingDownload(
            PendingDownloadEntity(
                videoId = videoId,
                reason = reason,
                title = title ?: song?.title.orEmpty(),
                thumbnail = thumbnail ?: song?.thumbnails,
                updatedAt = Clock.System.now().toEpochMilliseconds(),
            ),
        )
    }

    override suspend fun clearPendingDownload(videoId: String) =
        withContext(Dispatchers.IO) { localDataSource.deletePendingDownload(videoId) }

    override suspend fun clearPendingDownloads(reason: Int?) =
        withContext(Dispatchers.IO) {
            if (reason == null) localDataSource.deleteAllPendingDownloads() else localDataSource.deletePendingDownloadsByReason(reason)
        }

    override suspend fun getMostPlayedLately(count: Int): List<String> =
        withContext(Dispatchers.IO) {
            val nowTime = now()
            val since = LocalDateTime(nowTime.date.minus(SMART_DOWNLOADS_WINDOW_DAYS, DateTimeUnit.DAY), nowTime.time)
            val top = mutableListOf<String>()
            for (videoId in rankBySmartDownloadScore(localDataSource.getSongPlaysSince(since), nowTime)) {
                if (top.size >= count) break
                val song = localDataSource.getSong(videoId) ?: continue
                if (MusicVideoType.isAudio(song.videoType) && !song.isLive) top += videoId
            }
            top
        }

    override suspend fun runSmartDownloads(count: Int): Int =
        withContext(Dispatchers.IO) {
            // Downloaded music only holds every automatic download, Smart downloads' removals included.
            if (AppNetwork.current.offlineOnly) return@withContext 0
            val mark = SongEntity.SMART_DOWNLOAD
            var queued = 0
            try {
                // Marks on songs that are no longer downloaded, or that the user now keeps (liked while
                // liked songs are auto-downloaded), come off first, so neither counts toward the limit
                // nor gets removed below. Album and playlist download states are not asked: opening an
                // album whose tracks are all downloaded marks it downloaded, which would claim songs
                // the user never claimed.
                localDataSource.clearCategoryFromNotDownloaded(mark)
                if (dataStoreManager.autoDownloadLikedSongs.first() == TRUE) localDataSource.clearCategoryFromLiked(mark)

                val nowTime = now()
                val since = LocalDateTime(nowTime.date.minus(SMART_DOWNLOADS_WINDOW_DAYS, DateTimeUnit.DAY), nowTime.time)
                val top = mutableListOf<SongEntity>()
                // Paused, failed or queued downloads the user started (Pause all leaves them not downloaded).
                val waiting =
                    listOf(PendingDownloadEntity.PAUSED, PendingDownloadEntity.FAILED, PendingDownloadEntity.QUEUED)
                        .flatMap { reason -> localDataSource.getPendingDownloadsByReason(reason) }
                        .mapTo(HashSet()) { it.videoId }
                for (videoId in rankBySmartDownloadScore(localDataSource.getSongPlaysSince(since), nowTime)) {
                    if (top.size >= count) break
                    val song = localDataSource.getSong(videoId) ?: continue
                    // Only what YouTube confirms is a song: videos, podcasts, live streams and rows of
                    // unknown type stay out.
                    if (!MusicVideoType.isAudio(song.videoType) || song.isLive) continue
                    // Downloaded or downloading without the mark: the user downloaded it themselves.
                    if (song.downloadState != DownloadState.STATE_NOT_DOWNLOADED && song.category != mark) continue
                    // Waiting for the user's Resume or Retry without the mark: theirs as well, never claimed.
                    if (song.category != mark && song.videoId in waiting) continue
                    top += song
                }

                top.filter { it.downloadState == DownloadState.STATE_NOT_DOWNLOADED }.forEach { song ->
                    // Downloaded music only or mobile data can come on mid-pass: the pass ends here,
                    // before it removes anything, so no download goes for one that cannot come in.
                    if (AppNetwork.current.offlineOnly || isOnMeteredNetwork()) return@withContext queued
                    // No row updated means the song was deleted meanwhile, and its file would belong to no row.
                    if (localDataSource.updateSongCategory(song.videoId, mark) > 0) {
                        downloadHandler.downloadTrack(song.videoId, song.title, song.thumbnails.orEmpty())
                        queued++
                    }
                }

                // Checked once more before removing: the downloads above may all have been in place already.
                if (AppNetwork.current.offlineOnly || isOnMeteredNetwork()) return@withContext queued
                // FIFO: the oldest marked download goes first, but never one still in today's top.
                val keep = top.mapTo(HashSet()) { it.videoId }
                val marked = localDataSource.getSongsByCategory(mark)
                var removed = 0
                for (song in marked) {
                    if (marked.size - removed <= count) break
                    if (song.videoId in keep) continue
                    // File first, mark second: if the process dies in between, the next pass finds the
                    // mark on a song that is no longer downloaded and clears it.
                    downloadHandler.removeDownload(song.videoId)
                    localDataSource.updateSongCategory(song.videoId, null)
                    removed++
                }
                Logger.i(TAG, "Smart downloads: ${top.size} kept, $queued queued, $removed removed")
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // A service start refused because the app went to the background, or a database error,
                // ends the pass here instead of crashing the app; the rest waits for the next pass.
                Logger.e(TAG, "Smart downloads stopped after $queued queued", e)
            }
            queued
        }

    override suspend fun clearSmartDownloads() {
        withContext(Dispatchers.IO) {
            val mark = SongEntity.SMART_DOWNLOAD
            try {
                // Songs the user now keeps only lose the mark; every other marked song is removed.
                if (dataStoreManager.autoDownloadLikedSongs.first() == TRUE) localDataSource.clearCategoryFromLiked(mark)
                val marked = localDataSource.getSongsByCategory(mark)
                marked.forEach { song ->
                    downloadHandler.removeDownload(song.videoId)
                    localDataSource.updateSongCategory(song.videoId, null)
                }
                Logger.i(TAG, "Smart downloads off: ${marked.size} removed")
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Logger.e(TAG, "Smart downloads clear stopped", e)
            }
        }
    }

    /**
     * The order below is the whole feature.
     *
     * A song is orphaned only once nothing points at it, so every cached container has to go first —
     * sweeping songs on their own found zero to delete, because eleven thousand of them were held
     * alive by playlists nobody prunes. Artists lead so the two tables keyed on `channelId` can be
     * measured against what is still followed; podcasts, albums and playlists follow; songs last,
     * then the satellite rows that were already orphaned before any of this ran.
     */
    override suspend fun clearHistoryAndOrphanedSongs(): Int =
        withContext(Dispatchers.IO) {
            persistLiveQueueBeforeSweep()
            // A watch may still hold plays from before, and hands them over when it is next in reach.
            dataStoreManager.putString(HISTORY_CLEARED_KEY, nowMillis().toString())
            localDataSource.deleteAllPlaybackEvents()
            val artists = localDataSource.deleteUnfollowedArtists()
            val notifications = localDataSource.deleteNotificationsOfUnfollowedArtists()
            val artistReleases = localDataSource.deleteFollowedArtistReleasesOfUnfollowedArtists()
            val artistMotion = localDataSource.deleteOrphanedArtistMotion()
            val podcasts = localDataSource.deleteUnfavoritedPodcasts()
            val albums = localDataSource.deleteUnreferencedAlbums()
            val playlists = localDataSource.deleteUnreferencedPlaylists()
            val orphans = localDataSource.getOrphanedSongIds()
            val removed = localDataSource.deleteSongsAndRelatedData(orphans)
            val satellites = localDataSource.deleteStaleSongSatellites()
            Logger.d(
                TAG,
                "Clear history: removed $removed of ${orphans.size} candidate songs, " +
                    "$artists artists, $notifications notifications, $artistReleases artist releases, " +
                    "$artistMotion artist motion rows, " +
                    "$podcasts podcasts, $albums albums, $playlists playlists, $satellites stale rows",
            )
            // Last, and outside every statement above: SQLite refuses VACUUM inside a transaction.
            // Without it the file stays fragmented and less space comes back than the user expects.
            // The checkpoint first folds the WAL — which every delete above just filled — back into
            // the main file, so VACUUM actually has those pages to reclaim.
            //
            // Failure here is not failure of the operation: every delete has already committed, so
            // letting it throw would show an error toast for work that actually succeeded. It only
            // costs some disk space, and the next run reclaims it.
            runCatching {
                localDataSource.checkpoint()
                localDataSource.vacuum()
            }.onFailure { Logger.e(TAG, "VACUUM after clearing history failed: ${it.message}") }
            removed
        }

    /**
     * Write whatever is playing right now into the `queue` table, so the sweep cannot delete it.
     *
     * The sweep spares songs found in `queue.listTrack`, but that table is only written on pause,
     * on track change, and on exit — and only when the user has "save recent song and queue" on.
     * Two ways that loses the current session: with the setting off the table is empty, and even
     * with it on, the endless queue keeps appending tracks that no save has caught up with yet.
     * Either way the song playing through the speakers looks orphaned and goes.
     *
     * Deliberately ignores that setting: this is not "remember my queue for next launch", it is
     * "do not delete what is on screen". Writing nothing when the queue is empty matters too —
     * overwriting a previously saved queue with an empty one would strip the protection instead of
     * adding it.
     */
    private suspend fun persistLiveQueueBeforeSweep() {
        val liveQueue = mediaPlayerHandler.queueData.value?.data?.listTracks.orEmpty()
        if (liveQueue.isEmpty()) return
        Logger.d(TAG, "Clear history: pinning ${liveQueue.size} queued tracks before the sweep")
        localDataSource.recoverQueue(QueueEntity(listTrack = liveQueue))
    }

    override fun getCanvasSong(max: Int): Flow<List<SongEntity>> =
        flow {
            emit(localDataSource.getCanvasSong(max))
        }.flowOn(Dispatchers.IO)

    override fun getSongById(id: String): Flow<SongEntity?> =
        flow {
            emit(localDataSource.getSong(id))
        }.flowOn(Dispatchers.IO)

    override fun getSongAsFlow(id: String) = localDataSource.getSongAsFlow(id)

    override fun getLikedSongsByArtist(channelId: String): Flow<List<SongEntity>> = localDataSource.getLikedSongsByArtist(channelId)

    override fun insertSong(songEntity: SongEntity): Flow<Long> = flow<Long> { emit(localDataSource.insertSong(songEntity)) }.flowOn(Dispatchers.IO)

    override fun updateThumbnailsSongEntity(
        thumbnail: String,
        videoId: String,
    ): Flow<Int> = flow { emit(localDataSource.updateThumbnailsSongEntity(thumbnail, videoId)) }.flowOn(Dispatchers.IO)

    override fun updateVideoTypeSongEntity(
        videoType: String,
        videoId: String,
    ): Flow<Int> = flow { emit(localDataSource.updateVideoTypeSongEntity(videoType, videoId)) }.flowOn(Dispatchers.IO)

    override suspend fun updateListenCount(videoId: String) =
        withContext(Dispatchers.IO) {
            localDataSource.updateListenCount(videoId)
        }

    override suspend fun resetTotalPlayTime(videoId: String) =
        withContext(Dispatchers.IO) {
            localDataSource.resetTotalPlayTime(videoId)
        }

    /**
     * Resolved lazily rather than taken in the constructor: the download handler is implemented in
     * the platform media modules, and pulling it in at construction time would make this repository
     * depend on them being built first.
     */
    private val downloadHandler: DownloadHandler by lazy { getKoin().get() }

    /**
     * Lazy for the same reason as [downloadHandler], and here it also breaks a cycle: the handler
     * already depends on this repository (it calls [recoverQueue] whenever it saves the queue).
     */
    private val mediaPlayerHandler: MediaPlayerHandler by lazy { getKoin().get() }

    /**
     * Note the side effect: liking a song can start a download, when the user has asked for that.
     *
     * Deliberately one-way. It fires only on the way *in* (`likeStatus == 1`) and only for songs
     * not already offline, so re-liking something you already have does not queue it twice, and
     * unliking never removes a file — the user downloaded it, only they should undo that.
     */
    override suspend fun updateLikeStatus(
        videoId: String,
        likeStatus: Int,
    ) = withContext(Dispatchers.Main) {
        localDataSource.updateLiked(likeStatus, videoId)
        // Downloaded music only pauses every automatic download until it is turned off.
        if (likeStatus == 1 && dataStoreManager.autoDownloadLikedSongs.first() == TRUE && !AppNetwork.current.offlineOnly) {
            val song = localDataSource.getSong(videoId)
            if (song != null && song.downloadState != DownloadState.STATE_DOWNLOADED) {
                Logger.d(TAG, "Auto-downloading liked song: $videoId")
                downloadHandler.downloadTrack(videoId, song.title, song.thumbnails.orEmpty())
            }
        }
//        if (dataStoreManager.combineLocalAndYouTubeLiked.first() == TRUE) {
//            if (likeStatus == 1) {
//                addToYouTubeLiked(videoId).collect { result ->
//                    Logger.d(TAG, "updateLikeStatus -> addToYouTubeLiked: $result")
//                }
//            } else {
//                removeFromYouTubeLiked(videoId).collect { result ->
//                    Logger.d(TAG, "updateLikeStatus -> removeFromYouTubeLiked: $result")
//                }
//            }
//        }
    }

    override fun updateSongInLibrary(
        inLibrary: LocalDateTime,
        videoId: String,
    ): Flow<Int> = flow { emit(localDataSource.updateSongInLibrary(inLibrary, videoId)) }

    override suspend fun updateDurationSeconds(
        durationSeconds: Int,
        videoId: String,
    ) = withContext(Dispatchers.Main) {
        localDataSource.updateDurationSeconds(
            durationSeconds,
            videoId,
        )
    }

    override fun getMostPlayedSongs(): Flow<List<SongEntity>> = localDataSource.getMostPlayedSongs()

    override suspend fun updateDownloadState(
        videoId: String,
        downloadState: Int,
    ) = withContext(Dispatchers.Main) {
        localDataSource.updateDownloadState(
            downloadState,
            videoId,
        )
    }

    override suspend fun insertSongInfo(songInfo: SongInfoEntity) =
        withContext(Dispatchers.IO) {
            localDataSource.insertSongInfo(songInfo)
        }

    override suspend fun getSongInfoEntity(videoId: String): Flow<SongInfoEntity?> =
        flow { emit(localDataSource.getSongInfo(videoId)) }.flowOn(Dispatchers.Main)

    override suspend fun recoverQueue(temp: List<Track>) {
        val queueEntity = QueueEntity(listTrack = temp)
        withContext(Dispatchers.IO) { localDataSource.recoverQueue(queueEntity) }
    }

    override suspend fun removeQueue() {
        withContext(Dispatchers.IO) { localDataSource.deleteQueue() }
    }

    override suspend fun getSavedQueue(): Flow<List<QueueEntity>?> =
        flow {
            emit(localDataSource.getQueue())
        }.flowOn(Dispatchers.IO)

    /**
     * With "Play audio version instead of MV in radio" on, a radio plays each recording as a song:
     * a video row YouTube also shipped as a song ([SongItem.counterpart], sent to a logged-in
     * client only) is swapped for that song, and a video with no song version — a fan remix or
     * mashup — is skipped. [isRadio] gates it because the setting is deliberately radio-scoped: a
     * playlist or album the user picked themselves must still play exactly what it contains.
     *
     * Only entries YouTube *named* as a video count as one. A null `musicVideoType` means the
     * response never said, which is not a claim of "audio" — those are kept rather than guessed at
     * (see [MusicVideoType]).
     *
     * This used to drop every video, which was harmless in a radio started from a song — measured
     * logged in (197 entries over four pages), the only videos in one were UGC. A radio started
     * from a VIDEO is nothing but videos (measured on a UGC seed: 38 OMV, 11 UGC, 1 podcast
     * episode, no song), so dropping emptied the queue outright. A page that still ends up empty —
     * no counterparts, as for a client that is not logged in — is kept as it came: a radio that
     * plays videos beats one that plays nothing.
     */
    private suspend fun List<SongItem>.preferAudioWhenRadioAudioOnly(isRadio: Boolean): List<SongItem> {
        if (!isRadio) return this
        if (dataStoreManager.radioAudioOnly.first() != TRUE) return this
        val songs =
            mapNotNull { item ->
                if (MusicVideoType.isVideoSong(item.musicVideoType)) {
                    item.counterpart?.takeIf { MusicVideoType.isAudio(it.musicVideoType) }
                } else {
                    item
                }
            }.distinctBy { it.id }
        val swapped = count { MusicVideoType.isVideoSong(it.musicVideoType) && MusicVideoType.isAudio(it.counterpart?.musicVideoType) }
        Logger.d(TAG, "Radio audio version: $size rows, $swapped swapped to the song, ${songs.size} kept")
        return songs.ifEmpty { this }
    }

    /**
     * Drops songs by AI channels from a radio, or from the radio Endless queue extends a queue with,
     * while that setting is on. Takes [isEndlessQueueId] rather than [isRadioQueueId]: a curated
     * `RDCLAK…` mix is a finite playlist, and playlists play what they contain.
     */
    private suspend fun List<SongItem>.skipAiArtists(isRadio: Boolean): List<SongItem> =
        if (isRadio) aiArtistFilter.skipAiArtists(this) { song -> song.artists.map { it.name } } else this

    /** Drops the songs and artists the user blocked, in the same queues [skipAiArtists] covers. */
    private suspend fun List<SongItem>.skipBlocked(isRadio: Boolean): List<SongItem> =
        if (isRadio) withoutBlocked(blockedContentRepository.blocked.first()) else this

    override fun getContinueTrack(
        playlistId: String,
        continuation: String,
        fromPlaylist: Boolean,
    ): Flow<Pair<ArrayList<Track>?, String?>> =
        flow {
            runCatching {
                var newContinuation: String? = null
                Logger.d(TAG, "getContinueTrack -> playlistId: $playlistId")
                Logger.d(TAG, "getContinueTrack -> continuation: $continuation")
                if (!fromPlaylist) {
                    youTube
                        .next(
                            if (playlistId.startsWith("RRDAMVM")) {
                                WatchEndpoint(videoId = playlistId.removePrefix("RRDAMVM"))
                            } else {
                                WatchEndpoint(playlistId = playlistId)
                            },
                            continuation = continuation,
                        ).onSuccess { next ->
                            val data: ArrayList<SongItem> = arrayListOf()
                            // Only this branch can be a radio — the `else` below continues a real
                            // playlist. `RRDAMVM…` counts as one too: it is YouTube's other
                            // spelling for the radio of a single video, which `isRadioQueueId`
                            // deliberately does not match because it never appears as a queue's
                            // own playlistId.
                            val isRadio =
                                playlistId.startsWith("RRDAMVM") || playlistId.isRadioQueueId()
                            data.addAll(
                                next.items
                                    .preferAudioWhenRadioAudioOnly(isRadio)
                                    .skipAiArtists(playlistId.startsWith("RRDAMVM") || playlistId.isEndlessQueueId())
                                    .skipBlocked(playlistId.startsWith("RRDAMVM") || playlistId.isEndlessQueueId()),
                            )
                            newContinuation = next.continuation
                            emit(Pair(data.toListTrack(), newContinuation))
                        }.onFailure { exception ->
                            exception.printStackTrace()
                            emit(Pair(null, null))
                        }
                } else {
                    youTube
                        .customQuery(
                            browseId = null,
                            continuation = continuation,
                            setLogin = true,
                        ).onSuccess { values ->
                            Logger.d(TAG, "getPlaylistData -> continue: $continuation")
                            Logger.d(TAG, "getPlaylistData -> values: ${values.onResponseReceivedActions}")
                            val dataMore: List<SongItem> =
                                values.onResponseReceivedActions
                                    ?.firstOrNull()
                                    ?.appendContinuationItemsAction
                                    ?.continuationItems
                                    ?.apply {
                                        Logger.w(TAG, "getContinueTrack -> dataMore: ${this.size}")
                                    }?.mapNotNull {
                                        NextPage.fromMusicResponsiveListItemRenderer(
                                            it.musicResponsiveListItemRenderer ?: return@mapNotNull null,
                                        )
                                    } ?: emptyList()
                            newContinuation =
                                values.getPlaylistContinuation()
                            emit(
                                Pair<ArrayList<Track>?, String?>(
                                    // A radio opened as a page pages through here, not the branch above.
                                    dataMore
                                        .skipAiArtists(playlistId.isEndlessQueueId())
                                        .skipBlocked(playlistId.isEndlessQueueId())
                                        .toListTrack(),
                                    newContinuation,
                                ),
                            )
                        }.onFailure {
                            Logger.e(TAG, "getContinueTrack -> Error: ${it.message}")
                            emit(Pair(null, null))
                        }
                }
            }
        }.flowOn(Dispatchers.IO)

    override fun getSongInfo(videoId: String): Flow<SongInfoEntity?> =
        flow {
            runCatching {
                val id =
                    if (videoId.contains(MERGING_DATA_TYPE.VIDEO)) {
                        videoId.removePrefix(MERGING_DATA_TYPE.VIDEO)
                    } else {
                        videoId
                    }
                youTube
                    .getSongInfo(id)
                    .onSuccess { songInfo ->
                        val song =
                            SongInfoEntity(
                                videoId = songInfo.videoId,
                                author = songInfo.author,
                                authorId = songInfo.authorId,
                                authorThumbnail = songInfo.authorThumbnail,
                                description = songInfo.description,
                                uploadDate = songInfo.uploadDate,
                                subscribers = songInfo.subscribers,
                                viewCount = songInfo.viewCount,
                                like = songInfo.like,
                                dislike = songInfo.dislike,
                            )
                        emit(song)
                        insertSongInfo(
                            song,
                        )
                    }.onFailure {
                        it.printStackTrace()
                        emit(getSongInfoEntity(videoId).lastOrNull())
                    }
            }
        }.flowOn(Dispatchers.IO)

    /**
     * Stores YouTube's rating on the song's row, where "Skip disliked songs" finds it the next time the
     * song starts, before any request. The player follows the row, so a dislike also ends the song playing.
     */
    private suspend fun keepLikeStatus(
        mediaId: String,
        status: YouTubeLikeStatus,
    ) {
        localDataSource.updateSongLikeStatus(status.name, mediaId.removePrefix(MERGING_DATA_TYPE.VIDEO))
    }

    override suspend fun getLikeStatus(videoId: String): Flow<YouTubeLikeStatus> =
        flow {
            runCatching {
                youTube
                    .getLikedInfo(videoId)
                    .onSuccess {
                        val status =
                            when (it) {
                                LikeStatus.LIKE -> YouTubeLikeStatus.LIKE
                                LikeStatus.DISLIKE -> YouTubeLikeStatus.DISLIKE
                                LikeStatus.INDIFFERENT -> YouTubeLikeStatus.INDIFFERENT
                            }
                        // Signed out, YouTube rates nothing: that answer must not wipe a stored dislike.
                        if (dataStoreManager.loggedIn.first() == TRUE) keepLikeStatus(videoId, status)
                        emit(status)
                    }.onFailure {
                        it.printStackTrace()
                        emit(YouTubeLikeStatus.INDIFFERENT)
                    }
            }
        }

    override suspend fun addToYouTubeLiked(mediaId: String?): Flow<Int> =
        flow {
            if (mediaId != null) {
                runCatching {
                    youTube
                        .addToLiked(mediaId)
                        .onSuccess {
                            Logger.d(TAG, "Liked -> Success: $it")
                            if (it == 200) keepLikeStatus(mediaId, YouTubeLikeStatus.LIKE)
                            emit(it)
                        }.onFailure {
                            it.printStackTrace()
                            emit(0)
                        }
                }
            }
        }.flowOn(Dispatchers.IO)

    override suspend fun addToYouTubeDisliked(mediaId: String?): Flow<Int> =
        flow {
            if (mediaId != null) {
                runCatching {
                    youTube
                        .addToDisliked(mediaId)
                        .onSuccess {
                            Logger.d(TAG, "Disliked -> Success: $it")
                            if (it == 200) keepLikeStatus(mediaId, YouTubeLikeStatus.DISLIKE)
                            emit(it)
                        }.onFailure {
                            it.printStackTrace()
                            emit(0)
                        }
                }
            }
        }.flowOn(Dispatchers.IO)

    override suspend fun removeFromYouTubeLiked(mediaId: String?): Flow<Int> =
        flow {
            if (mediaId != null) {
                runCatching {
                    youTube
                        .removeFromLiked(mediaId)
                        .onSuccess {
                            Logger.d(TAG, "Liked -> Success: $it")
                            if (it == 200) keepLikeStatus(mediaId, YouTubeLikeStatus.INDIFFERENT)
                            emit(it)
                        }.onFailure {
                            it.printStackTrace()
                            emit(0)
                        }
                }
            }
        }.flowOn(Dispatchers.IO)

    override fun downloadToFile(
        track: Track,
        path: String,
        videoId: String,
        isVideo: Boolean,
    ): Flow<DownloadProgress> =
        youTube
            .download(
                track.toSongItemForDownload(),
                path,
                videoId,
                isVideo,
            ).map {
                DownloadProgress(
                    audioDownloadProgress = it.audioDownloadProgress,
                    videoDownloadProgress = it.videoDownloadProgress,
                    downloadSpeed = it.downloadSpeed,
                    errorMessage = it.errorMessage,
                    isMerging = it.isMerging,
                    isError = it.isError,
                    isDone = it.isDone,
                )
            }

    override fun getRelatedData(videoId: String): Flow<Resource<Pair<List<Track>, String?>>> =
        flow {
            runCatching {
                youTube
                    .next(WatchEndpoint(videoId = videoId))
                    .onSuccess { next ->
                        val data: ArrayList<SongItem> = arrayListOf()
                        // Always a radio, though not directly: `next(videoId)` alone answers with
                        // just two rows — the song itself and an `automixPreviewVideoRenderer`
                        // pointing at its `RDAMVM…` radio. `YouTube.next` follows that pointer and
                        // splices the radio in, so everything here past the first row is radio
                        // content, and this is what extends the queue once it runs dry.
                        data.addAll(
                            next.items
                                .filter { it.id != videoId }
                                .toSet()
                                .toList()
                                .preferAudioWhenRadioAudioOnly(isRadio = true)
                                .skipAiArtists(isRadio = true)
                                .skipBlocked(isRadio = true),
                        )
                        val nextContinuation = next.continuation
                        emit(Resource.Success<Pair<List<Track>, String?>>(Pair(data.toListTrack().toList(), nextContinuation)))
                    }.onFailure { exception ->
                        exception.printStackTrace()
                        emit(Resource.Error<Pair<List<Track>, String?>>(exception.message.toString()))
                    }
            }
        }.flowOn(Dispatchers.IO)

    override fun getComments(videoId: String): Flow<Resource<YouTubeCommentsPage?>> =
        flow {
            youTube
                .comments(videoId)
                .onSuccess {
                    Logger.i(
                        COMMENTS_TAG,
                        if (it == null) "Comments for $videoId: turned off" else "Comments for $videoId: ${it.header?.countText}, ${it.comments.size} on the first page",
                    )
                    emit(Resource.Success<YouTubeCommentsPage?>(it?.toYouTubeCommentsPage()))
                }
                .onFailure {
                    Logger.e(COMMENTS_TAG, "Comments for $videoId failed", it)
                    emit(Resource.Error<YouTubeCommentsPage?>(it.message.toString()))
                }
        }.flowOn(Dispatchers.IO)

    override fun getCommentsPage(token: String): Flow<Resource<YouTubeCommentsPage>> =
        flow {
            youTube
                .commentsPage(token)
                .onSuccess { emit(Resource.Success(it.toYouTubeCommentsPage())) }
                .onFailure {
                    Logger.e(COMMENTS_TAG, "Comments page failed", it)
                    emit(Resource.Error<YouTubeCommentsPage>(it.message.toString()))
                }
        }.flowOn(Dispatchers.IO)

    override fun postComment(
        createCommentParams: String,
        text: String,
    ): Flow<Resource<YouTubeComment?>> =
        flow {
            youTube
                .createComment(createCommentParams, text)
                .onSuccess {
                    Logger.i(COMMENTS_TAG, "Comment posted, returned=${it != null}")
                    emit(Resource.Success<YouTubeComment?>(it?.toYouTubeComment()))
                }.onFailure {
                    Logger.e(COMMENTS_TAG, "Posting a comment failed", it)
                    emit(Resource.Error<YouTubeComment?>(it.message.toString()))
                }
        }.flowOn(Dispatchers.IO)

    override fun postCommentReply(
        createReplyParams: String,
        text: String,
    ): Flow<Resource<YouTubeComment?>> =
        flow {
            youTube
                .createCommentReply(createReplyParams, text)
                .onSuccess {
                    Logger.i(COMMENTS_TAG, "Reply posted, returned=${it != null}")
                    emit(Resource.Success<YouTubeComment?>(it?.toYouTubeComment()))
                }.onFailure {
                    Logger.e(COMMENTS_TAG, "Posting a reply failed", it)
                    emit(Resource.Error<YouTubeComment?>(it.message.toString()))
                }
        }.flowOn(Dispatchers.IO)

    override fun performCommentAction(action: String): Flow<Resource<Unit>> =
        flow {
            youTube
                .performCommentAction(action)
                .onSuccess { emit(Resource.Success(Unit)) }
                .onFailure {
                    Logger.e(COMMENTS_TAG, "Comment action failed", it)
                    emit(Resource.Error<Unit>(it.message.toString()))
                }
        }.flowOn(Dispatchers.IO)

    override fun getRadioFromEndpoint(endpoint: YouTubeWatchEndpoint): Flow<Resource<Pair<List<Track>, String?>>> =
        flow {
            runCatching {
                youTube
                    .next(endpoint.toWatchEndpoint())
                    .onSuccess { next ->
                        val items =
                            next.items
                                .preferAudioWhenRadioAudioOnly(
                                    isRadio = endpoint.playlistId?.isRadioQueueId() == true,
                                ).skipAiArtists(isRadio = endpoint.playlistId?.isEndlessQueueId() == true)
                                .skipBlocked(isRadio = endpoint.playlistId?.isEndlessQueueId() == true)
                        emit(Resource.Success(Pair(items.toListTrack(), next.continuation)))
                    }.onFailure {
                        it.printStackTrace()
                        emit(Resource.Error(it.message ?: "Error"))
                    }
            }
        }
}

private const val SMART_DOWNLOADS_WINDOW_DAYS = 30
private const val SMART_DOWNLOADS_HALF_LIFE_DAYS = 14.0
private const val MILLIS_PER_DAY = 86_400_000.0

/**
 * The songs in [plays], best Smart downloads score first. Each play adds how much of the song was
 * heard (0..1; a song with no stored length counts as heard in full) times how recent it is, halving
 * every 14 days: a song played through this week outranks one played more often a month ago, and a
 * play skipped at a quarter counts a quarter. Ties go to the song played most recently.
 *
 * Both sides are encoded the way `Converters` stores timestamps (the local wall clock read as UTC),
 * so their difference is the real age whatever the device's time zone.
 */
private fun rankBySmartDownloadScore(
    plays: List<SongPlaySample>,
    now: LocalDateTime,
): List<String> {
    val nowMillis = now.toInstant(TimeZone.UTC).toEpochMilliseconds()
    val scores = HashMap<String, Double>()
    val lastPlayed = HashMap<String, Long>()
    for (play in plays) {
        val playedMillis = play.timestamp.toInstant(TimeZone.UTC).toEpochMilliseconds()
        val heard =
            if (play.durationSecond > 0) (play.listenedSecond.toDouble() / play.durationSecond).coerceIn(0.0, 1.0) else 1.0
        val ageDays = ((nowMillis - playedMillis) / MILLIS_PER_DAY).coerceAtLeast(0.0)
        scores[play.videoId] = (scores[play.videoId] ?: 0.0) + heard * 0.5.pow(ageDays / SMART_DOWNLOADS_HALF_LIFE_DAYS)
        lastPlayed[play.videoId] = maxOf(lastPlayed[play.videoId] ?: playedMillis, playedMillis)
    }
    return scores.keys.sortedWith(
        compareByDescending<String> { scores.getValue(it) }.thenByDescending { lastPlayed.getValue(it) },
    )
}
