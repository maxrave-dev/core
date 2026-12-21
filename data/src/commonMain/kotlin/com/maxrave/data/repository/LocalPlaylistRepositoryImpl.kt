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

@file:Suppress("ktlint:standard:no-wildcard-imports")

package com.maxrave.data.repository

import androidx.paging.Pager
import androidx.paging.PagingConfig
import androidx.paging.PagingData
import com.maxrave.data.db.Converters
import com.maxrave.data.db.datasource.LocalDataSource
import com.maxrave.data.io.readLocalImageBytes
import com.maxrave.data.extension.getFullDataFromDB
import com.maxrave.data.mapping.toListTrack
import com.maxrave.data.mapping.toTrack
import com.maxrave.data.paging.LocalPlaylistPagingSource
import com.maxrave.data.paging.LocalPlaylistTimeBasedPagingSource
import com.maxrave.data.parser.parseSetVideoId
import com.maxrave.domain.data.entities.DownloadState
import com.maxrave.domain.data.entities.LocalPlaylistEntity
import com.maxrave.domain.data.entities.LocalPlaylistEntity.YouTubeSyncState.Synced
import com.maxrave.domain.data.entities.LocalPlaylistEntity.YouTubeSyncState.Syncing
import com.maxrave.domain.data.entities.PairSongLocalPlaylist
import com.maxrave.domain.data.entities.SetVideoIdEntity
import com.maxrave.domain.data.entities.SongEntity
import com.maxrave.domain.data.model.browse.album.Track
import com.maxrave.domain.data.model.browse.playlist.PlaylistState
import com.maxrave.domain.extension.now
import com.maxrave.domain.repository.LocalPlaylistRepository
import com.maxrave.domain.utils.FilterState
import com.maxrave.domain.utils.LocalResource
import com.maxrave.domain.utils.toListVideoId
import com.maxrave.domain.utils.toSongEntity
import com.maxrave.domain.utils.wrapDataResource
import com.maxrave.domain.utils.wrapMessageResource
import com.maxrave.kotlinytmusicscraper.YouTube
import com.maxrave.kotlinytmusicscraper.extension.verifyYouTubePlaylistId
import com.maxrave.kotlinytmusicscraper.models.MusicShelfRenderer
import com.maxrave.kotlinytmusicscraper.models.SongItem
import com.maxrave.kotlinytmusicscraper.models.response.SearchResponse
import com.maxrave.kotlinytmusicscraper.pages.NextPage
import com.maxrave.kotlinytmusicscraper.pages.SearchPage
import com.maxrave.kotlinytmusicscraper.parser.getPlaylistContinuation
import com.maxrave.kotlinytmusicscraper.parser.playlistContinuationContents
import com.maxrave.logger.Logger
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.datetime.LocalDateTime
import com.maxrave.domain.mediaservice.handler.DownloadHandler
import org.koin.mp.KoinPlatform.getKoin
import com.maxrave.ktorext.network.AppNetwork
import com.maxrave.domain.utils.isLive

private const val TAG = "LocalPlaylistRepositoryImpl"

internal class LocalPlaylistRepositoryImpl(
    private val localDataSource: LocalDataSource,
    private val youTube: YouTube,
) : LocalPlaylistRepository {
    private val downloadHandler: DownloadHandler by lazy { getKoin().get() }
    override fun getLocalPlaylist(id: Long) =
        wrapDataResource {
            localDataSource.getLocalPlaylist(id)
        }

    override fun getAllLocalPlaylists(): Flow<List<LocalPlaylistEntity>> =
        flow {
            val list =
                getFullDataFromDB { limit, offset ->
                    localDataSource.getAllLocalPlaylists(limit, offset)
                }
            emit(list)
        }.flowOn(Dispatchers.IO)

    override suspend fun updateLocalPlaylistTracks(
        tracks: List<String>,
        id: Long,
    ) = withContext(Dispatchers.IO) { localDataSource.updateLocalPlaylistTracks(tracks, id) }

    override suspend fun updateLocalPlaylistDownloadState(
        downloadState: Int,
        id: Long,
    ) = withContext(Dispatchers.IO) {
        localDataSource.updateLocalPlaylistDownloadState(
            downloadState,
            id,
        )
    }

    override suspend fun updateLocalPlaylistYouTubePlaylistSyncState(
        id: Long,
        syncState: Int,
    ) = withContext(Dispatchers.IO) {
        localDataSource.updateLocalPlaylistYouTubePlaylistSyncState(id, syncState)
    }

    override fun downloadStateFlow(id: Long): Flow<Int> = localDataSource.getDownloadStateFlowOfLocalPlaylist(id)

    override fun getAllDownloadingLocalPlaylists(): Flow<List<LocalPlaylistEntity>> =
        flow {
            emit(
                getFullDataFromDB { limit, offset ->
                    localDataSource.getAllDownloadingLocalPlaylists(limit, offset)
                },
            )
        }.flowOn(Dispatchers.IO)

    override fun listTrackFlow(id: Long): Flow<List<String>> =
        localDataSource
            .getListTracksFlowOfLocalPlaylist(id)
            .map { Converters().fromString(it.firstOrNull()) ?: emptyList() }

    override fun searchTracks(
        id: Long,
        query: String,
        limit: Int,
    ): Flow<List<Pair<SongEntity, PairSongLocalPlaylist>>> =
        flow {
            val pairs = localDataSource.searchPlaylistPairSong(id, query, limit)
            if (pairs.isEmpty()) {
                emit(emptyList())
                return@flow
            }
            // Two steps, the same shape LocalPlaylistPagingSource uses: the join narrows the rows,
            // then the songs are fetched by id. Re-sorted by the pair order afterwards because the
            // id lookup returns them in whatever order the database finds them.
            val byId = localDataSource.getSongByListVideoIdFull(pairs.map { it.songId }).associateBy { it.videoId }
            emit(pairs.mapNotNull { pair -> byId[pair.songId]?.let { it to pair } })
        }.flowOn(Dispatchers.IO)

    override fun getTracksPaging(
        id: Long,
        filter: FilterState,
    ): Flow<PagingData<Pair<SongEntity, PairSongLocalPlaylist>>> {
        if (filter == FilterState.CustomOrder || filter == FilterState.Title) {
            return Pager(
                config = PagingConfig(pageSize = 100, prefetchDistance = 5),
                pagingSourceFactory = {
                    LocalPlaylistPagingSource(
                        playlistId = id,
                        filter = filter,
                        localDataSource = localDataSource,
                    )
                },
            ).flow
        } else {
            return Pager(
                config = PagingConfig(pageSize = 100, prefetchDistance = 5),
                pagingSourceFactory = {
                    LocalPlaylistTimeBasedPagingSource(
                        playlistId = id,
                        filter = filter,
                        localDataSource = localDataSource,
                    )
                },
            ).flow
        }
    }

    override suspend fun getFullPlaylistTracks(
        id: Long,
        filterState: FilterState,
    ): List<SongEntity> {
        val playlist = localDataSource.getLocalPlaylist(id) ?: return emptyList()
        Logger.d(TAG, "getFullPlaylistTracks: $playlist")
        // Older first and newer first are position ASC and DESC (their time only cuts the screen's
        // pages), so both read the custom order, newer first reversed; title pages by title.
        val pagedBy = if (filterState == FilterState.Title) FilterState.Title else FilterState.CustomOrder
        val tracks = mutableListOf<SongEntity>()
        var currentPage = 0
        while (true) {
            val pairs =
                localDataSource.getPlaylistPairSongByOffset(
                    playlistId = id,
                    filterState = pagedBy,
                    offset = currentPage,
                )
            if (pairs.isNullOrEmpty()) {
                break
            }
            val songs =
                localDataSource
                    .getSongByListVideoIdFull(
                        pairs.map { it.songId },
                    )
            val idValue = songs.associateBy { it.videoId }
            val sorted =
                pairs.mapNotNull {
                    idValue[it.songId]
                }
            tracks.addAll(sorted)
            currentPage++
        }
        return if (filterState == FilterState.NewerFirst) tracks.reversed() else tracks
    }

    override fun insertLocalPlaylist(
        localPlaylist: LocalPlaylistEntity,
        successMessage: String,
    ): Flow<LocalResource<String>> =
        wrapMessageResource(
            successMessage = successMessage,
        ) {
            localDataSource.insertLocalPlaylist(localPlaylist)
        }

    override fun deleteLocalPlaylist(
        id: Long,
        successMessage: String,
    ) = wrapMessageResource(
        successMessage = successMessage,
    ) {
        localDataSource.deleteLocalPlaylist(id)
    }

    override fun updateTitleLocalPlaylist(
        id: Long,
        newTitle: String,
        updatedMessage: String,
        updatedYtMessage: String,
        errorMessage: String,
    ): Flow<LocalResource<String>> =
        flow {
            emit(LocalResource.Loading<String>())
            runCatching {
                localDataSource.updateLocalPlaylistTitle(id = id, title = newTitle)
            }.onSuccess {
                emit(LocalResource.Success(updatedMessage))
                val localPlaylist = localDataSource.getLocalPlaylist(id)
                val ytId = localPlaylist?.youtubePlaylistId
                if (ytId != null) {
                    youTube
                        .editPlaylist(ytId, newTitle)
                        .onSuccess {
                            emit(LocalResource.Success(updatedYtMessage))
                        }.onFailure {
                            emit(LocalResource.Error<String>(it.message ?: errorMessage))
                        }
                }
            }.onFailure {
                emit(LocalResource.Error<String>(it.message ?: errorMessage))
            }
        }.flowOn(Dispatchers.IO)

    override fun updateThumbnailLocalPlaylist(
        id: Long,
        newThumbnail: String,
        successMessage: String,
    ) = flow<LocalResource<String>> {
        emit(LocalResource.Loading())
        runCatching {
            localDataSource.updateLocalPlaylistThumbnail(id = id, thumbnail = newThumbnail)
            pushCustomThumbnailToYouTube(id, newThumbnail)
        }.onSuccess { youTubeError ->
            // The image IS saved locally either way. Reporting the YouTube half as an error anyway
            // is deliberate: the user pressed this to change the cover of a synced playlist, and
            // silently keeping the old one on YouTube is the failure they need to know about.
            if (youTubeError == null) {
                emit(LocalResource.Success(successMessage))
            } else {
                emit(LocalResource.Error<String>(youTubeError))
            }
        }.onFailure {
            emit(LocalResource.Error<String>(it.message ?: "Error updating playlist thumbnail"))
        }
    }.flowOn(Dispatchers.IO)

    override fun updateDownloadState(
        id: Long,
        downloadState: Int,
        successMessage: String,
    ) = wrapMessageResource(
        successMessage = successMessage,
    ) {
        localDataSource.updateLocalPlaylistDownloadState(id = id, downloadState = downloadState)
    }

    override fun syncYouTubePlaylistToLocalPlaylist(
        playlist: PlaylistState,
        tracks: List<Track>,
        successMessage: String,
        errorMessage: String,
    ): Flow<LocalResource<String>> =
        flow<LocalResource<String>> {
            emit(LocalResource.Loading())
            val localPlaylistEntity =
                LocalPlaylistEntity(
                    title = playlist.title,
                    thumbnail = playlist.thumbnail,
                    youtubePlaylistId = playlist.id,
                    tracks = tracks.toListVideoId(),
                    downloadState = DownloadState.STATE_NOT_DOWNLOADED,
                    syncState = Syncing,
                )
            runBlocking { localDataSource.insertLocalPlaylist(localPlaylistEntity) }
            val localPlaylistId =
                localDataSource.getLocalPlaylistByYoutubePlaylistId(playlist.id)?.id
                    ?: throw Exception(errorMessage)
            tracks.forEachIndexed { i, track ->
                runBlocking {
                    localDataSource.insertSong(
                        track.toSongEntity(),
                    )
                    localDataSource.insertPairSongLocalPlaylist(
                        PairSongLocalPlaylist(
                            playlistId = localPlaylistId,
                            songId = track.videoId,
                            position = i,
                            inPlaylist = now(),
                        ),
                    )
                }
            }
            val ytPlaylistId = playlist.id
            val id = ytPlaylistId.verifyYouTubePlaylistId()
            youTube
                .customQuery(browseId = id, setLogin = true)
                .onSuccess { res ->
                    val listContent: ArrayList<MusicShelfRenderer.Content> = arrayListOf()
                    val data =
                        res.contents
                            ?.twoColumnBrowseResultsRenderer
                            ?.secondaryContents
                            ?.sectionListRenderer
                            ?.contents
                            ?.firstOrNull()
                            ?.musicPlaylistShelfRenderer
                            ?.contents
                    data?.let { listContent.addAll(it) }
                    // Follow the track shelf's own continuation, as the playlist screen does. The
                    // section list's token leads to a carousel of other playlists, not to the next
                    // tracks, so every track past the first page (100) was left without a setVideoId.
                    var continueParam = res.getPlaylistContinuation()
                    // A token seen twice would loop forever.
                    val seenContinuations = mutableSetOf<String>()
                    while (continueParam != null && seenContinuations.add(continueParam)) {
                        youTube
                            .customQuery(
                                "",
                                continuation = continueParam,
                                setLogin = true,
                            ).onSuccess { values ->
                                values.playlistContinuationContents()?.let { listContent.addAll(it) }
                                continueParam = values.getPlaylistContinuation()
                            }.onFailure { continueParam = null }
                    }
                    if (listContent.isEmpty()) {
                        emit(LocalResource.Error("Can't get setVideoId"))
                    }
                    val parsed = parseSetVideoId(ytPlaylistId, listContent)
                    if (parsed.isEmpty()) {
                        emit(LocalResource.Error("Can't get setVideoId"))
                    }
                    parsed.forEach { setVideoId ->
                        localDataSource.insertSetVideoId(setVideoId)
                    }
                    localDataSource.updateLocalPlaylistYouTubePlaylistSyncState(
                        localPlaylistId,
                        Synced,
                    )
                    emit(LocalResource.Success(successMessage))
                }.onFailure {
                    emit(LocalResource.Error("Can't get setVideoId"))
                }
        }.flowOn(
            Dispatchers.IO,
        )

    /**
     * Sync local playlist to YouTube playlist
     * return youtubePlaylistId
     * @param playlistId
     * @return Flow<LocalResource<String>>
     */
    override fun syncLocalPlaylistToYouTubePlaylist(
        playlistId: Long,
        successMessage: String,
        errorMessage: String,
    ) = flow<LocalResource<String>> {
        emit(LocalResource.Loading())
        val playlist = localDataSource.getLocalPlaylist(playlistId) ?: return@flow
        val res =
            youTube.createPlaylist(
                playlist.title,
                playlist.tracks,
            )
        val value = res.getOrNull()
        if (res.isSuccess && value != null) {
            val ytId = value.playlistId
            Logger.d(TAG, "syncLocalPlaylistToYouTubePlaylist: $ytId")
            youTube
                .getYouTubePlaylistFullTracksWithSetVideoId(ytId)
                .onSuccess { list ->
                    Logger.d(TAG, "syncLocalPlaylistToYouTubePlaylist: onSuccess song ${list.map { it.first.title }}")
                    Logger.d(TAG, "syncLocalPlaylistToYouTubePlaylist: onSuccess setVideoId ${list.map { it.second }}")
                    list.forEach { new ->
                        localDataSource.insertSong(new.first.toTrack().toSongEntity())
                        localDataSource.insertSetVideoId(
                            SetVideoIdEntity(
                                videoId = new.first.id,
                                setVideoId = new.second,
                                youtubePlaylistId = ytId,
                            ),
                        )
                    }
                    if (list.isEmpty()) Logger.w(TAG, "syncLocalPlaylistToYouTubePlaylist: SetVideoIds Empty list")
                    localDataSource.updateLocalPlaylistYouTubePlaylistId(playlistId, ytId)
                    localDataSource.updateLocalPlaylistYouTubePlaylistSyncState(playlistId, Synced)
                    // Carry a cover the user picked over to the new YouTube playlist. Without this
                    // the playlist arrives wearing YouTube's own four-song collage, which is what
                    // the user was trying to replace in the first place.
                    //
                    // The returned reason is deliberately dropped HERE and only logged: the sync
                    // itself has already succeeded, and reporting a cover problem as a sync error
                    // would tell the user the playlist did not sync when it did. The other caller,
                    // where changing the cover IS the whole operation, does surface it.
                    pushCustomThumbnailToYouTube(playlistId, playlist.thumbnail)
                    Logger.d(TAG, "syncLocalPlaylistToYouTubePlaylist: $ytId")
                    emit(LocalResource.Success(ytId))
                }.onFailure {
                    emit(LocalResource.Error(it.message ?: errorMessage))
                }
        } else {
            val e = res.exceptionOrNull()
            e?.printStackTrace()
            emit(LocalResource.Error(e?.message ?: errorMessage))
        }
    }

    /**
     * Mirrors a locally picked cover onto the YouTube playlist backing this local one.
     *
     * Silent on every failure. It is a best-effort extra on top of an operation the user already
     * considers done — the cover is saved locally either way, and a signed-out account or a revoked
     * file permission must not turn "cover changed" into an error.
     */
    private suspend fun pushCustomThumbnailToYouTube(
        playlistId: Long,
        thumbnail: String?,
    ): String? {
        // Returns null when there was nothing to do or the upload worked, and a reason when the
        // user should be told. Two of the three "nothing to do" cases are NOT failures: a playlist
        // that is not synced has no YouTube cover to set, and a http(s) thumbnail is one this app
        // derived from a track rather than something the user picked — pushing that back would
        // overwrite the cover with art nobody chose.
        val ytId =
            runCatching {
                localDataSource
                    .getLocalPlaylist(playlistId)
                    ?.youtubePlaylistId
                    ?.takeIf { it.isNotBlank() }
            }.getOrNull()
        if (ytId == null) {
            Logger.d(TAG, "Cover push skipped for $playlistId: playlist is not synced to YouTube")
            return null
        }
        val uri = thumbnail?.takeIf { it.isNotBlank() && !it.startsWith("http") }
        if (uri == null) {
            Logger.d(TAG, "Cover push skipped for $playlistId: not a locally picked image ($thumbnail)")
            return null
        }
        val bytes = readLocalImageBytes(uri)
        if (bytes == null) {
            Logger.w(TAG, "Cover push failed for $playlistId: could not read $uri")
            return "Could not read the selected image"
        }
        Logger.d(TAG, "Uploading cover for $playlistId -> $ytId (${bytes.size} bytes)")
        return youTube
            .setPlaylistCustomThumbnail(ytId, bytes)
            .fold(
                onSuccess = { status ->
                    Logger.d(TAG, "Cover uploaded for $ytId, status $status")
                    if (status in 200..299) null else "YouTube rejected the cover (HTTP $status)"
                },
                onFailure = {
                    Logger.e(TAG, "Cover upload failed for $ytId: ${it.message}")
                    it.message ?: "Could not update the cover on YouTube"
                },
            )
    }

    override fun unsyncLocalPlaylist(
        id: Long,
        successMessage: String,
    ) = wrapMessageResource(
        successMessage = successMessage,
    ) {
        localDataSource.unsyncLocalPlaylist(id)
    }

    override fun updateSyncState(
        id: Long,
        syncState: Int,
        successMessage: String,
    ) = wrapMessageResource(
        successMessage = successMessage,
    ) {
        localDataSource.updateLocalPlaylistYouTubePlaylistSyncState(id, syncState)
    }

    override fun updateYouTubePlaylistId(
        id: Long,
        youtubePlaylistId: String,
        successMessage: String,
    ) = wrapMessageResource(
        successMessage = successMessage,
    ) {
        localDataSource.updateLocalPlaylistYouTubePlaylistId(id, youtubePlaylistId)
    }

    override fun updateListTrackSynced(id: Long) =
        flow<Boolean> {
            val localPlaylist = localDataSource.getLocalPlaylist(id) ?: return@flow
            val tracks = localPlaylist.tracks ?: emptyList()
            val currentTracks = tracks.toMutableList()
            localPlaylist.youtubePlaylistId?.let { ytId ->
                Logger.d(TAG, "updateListTrackSynced: $ytId")
                youTube
                    .getYouTubePlaylistFullTracksWithSetVideoId(ytId)
                    .onSuccess { list ->
                        Logger.d(TAG, "updateListTrackSynced: onSuccess ${list.map { it.first.title }}")
                        val newTrack =
                            list
                                .map { it.first }
                                .toListTrack()
                                .map { it.videoId }
                                .toMutableSet()
                                .subtract(tracks.toMutableSet())
                        val newTrackList = list.filter { newTrack.contains(it.first.id) }
                        Logger.w(TAG, "updateListTrackSynced: newTrackList ${newTrackList.map { it.first.title }}")
                        newTrackList.forEach { new ->
                            localDataSource.insertSong(new.first.toTrack().toSongEntity())
                            Logger.i(TAG, "insertSong: ${new.first.toTrack().toSongEntity()}")
                            localDataSource.insertPairSongLocalPlaylist(
                                PairSongLocalPlaylist(
                                    playlistId = id,
                                    songId = new.first.id,
                                    position = currentTracks.size,
                                    inPlaylist = now(),
                                ),
                            )
                            localDataSource.insertSetVideoId(
                                SetVideoIdEntity(
                                    videoId = new.first.id,
                                    setVideoId = new.second,
                                    youtubePlaylistId = ytId,
                                ),
                            )
                            currentTracks.add(new.first.id)
                        }
                        localDataSource.updateLocalPlaylistTracks(currentTracks, id).let {
                            emit(true)
                        }
                    }.onFailure { e ->
                        Logger.e(TAG, "updateListTrackSynced: onFailure ${e.message}")
                        e.printStackTrace()
                        emit(false)
                    }
            }
            emit(false)
        }

    // Update
    override fun addTrackToLocalPlaylist(
        id: Long,
        song: SongEntity,
        successMessage: String,
        updatedYtMessage: String,
        errorMessage: String,
    ): Flow<LocalResource<String>> =
        flow {
            emit(LocalResource.Loading())
            val checkSong = localDataSource.getSong(song.videoId)
            if (checkSong == null) {
                localDataSource.insertSong(song)
            }
            val localPlaylist = localDataSource.getLocalPlaylist(id) ?: return@flow
            val nextPosition = localPlaylist.tracks?.size ?: 0
            val nextPair =
                PairSongLocalPlaylist(
                    playlistId = id,
                    songId = song.videoId,
                    position = nextPosition,
                    inPlaylist = now(),
                )
            runBlocking {
                localDataSource.insertPairSongLocalPlaylist(nextPair)
                localDataSource.updateLocalPlaylistTracks(
                    localPlaylist.tracks?.plus(song.videoId) ?: mutableListOf(song.videoId),
                    id,
                )
            }
            // Emit success message
            emit(LocalResource.Success(successMessage))

            // Add to YouTube playlist
            val ytId = localPlaylist.youtubePlaylistId
            if (ytId != null) {
                youTube
                    .addPlaylistItem(ytId, song.videoId)
                    .onSuccess {
                        val data = it.playlistEditResults
                        if (data.isNotEmpty()) {
                            for (d in data) {
                                localDataSource.insertSetVideoId(
                                    SetVideoIdEntity(
                                        videoId = d.playlistEditVideoAddedResultData.videoId,
                                        setVideoId = d.playlistEditVideoAddedResultData.setVideoId,
                                        youtubePlaylistId = ytId,
                                    ),
                                )
                            }
                            emit(LocalResource.Success(updatedYtMessage))
                        } else {
                            emit(LocalResource.Error<String>("$errorMessage: Empty playlistEditResults"))
                        }
                    }.onFailure {
                        emit(LocalResource.Error<String>("$errorMessage: ${it.message}"))
                    }
            }

            // A downloaded playlist downloads what is added to it here, mobile data included: the user
            // just asked for it. Downloaded music only holds it back like every automatic download.
            // Last, after YouTube has the song: Desktop waits here for the whole download, and a
            // download service Android refuses to start must not cost the YouTube update.
            if ((localPlaylist.downloadState == DownloadState.STATE_DOWNLOADED || localPlaylist.downloadState == DownloadState.STATE_DOWNLOADING) &&
                !AppNetwork.current.offlineOnly
            ) {
                try {
                    localDataSource.getSong(song.videoId)?.takeIf { it.downloadState == DownloadState.STATE_NOT_DOWNLOADED && !it.isLive }?.let {
                        downloadHandler.downloadTrack(it.videoId, it.title, it.thumbnails.orEmpty())
                    }
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (e: Exception) {
                    Logger.w(TAG, "Download of a song added to a downloaded playlist did not start: ${e.message}")
                }
            }
        }.flowOn(Dispatchers.IO)

    override fun removeTrackFromLocalPlaylist(
        id: Long,
        song: SongEntity,
        pairId: Int,
        successMessage: String,
        updatedYtMessage: String,
        errorMessage: String,
    ): Flow<LocalResource<String>> =
        flow {
            emit(LocalResource.Loading())
            val localPlaylist = localDataSource.getLocalPlaylist(id) ?: return@flow
            val ytPlaylistId = localPlaylist.youtubePlaylistId
            // Which copy of the song this row is, in playlist order, taken before the row goes. Only
            // needed with copies: YouTube keeps one entry per copy, but set_video_id keeps one
            // setVideoId per song, so the entry has to be picked by this rank instead.
            val copyRank =
                if (ytPlaylistId != null) {
                    localDataSource
                        .getAllPlaylistPairSongByPosition(id)
                        .filter { it.songId == song.videoId }
                        .sortedWith(compareBy({ it.position }, { it.id }))
                        .takeIf { it.size > 1 }
                        ?.indexOfFirst { it.id == pairId }
                        ?.takeIf { it >= 0 }
                } else {
                    null
                }
            // Only the picked row goes: removing by videoId dropped every copy from the list while
            // `tracks` kept one, so the song vanished yet could not be added again (#2933).
            if (!localDataSource.removePairSongFromLocalPlaylist(id, song.videoId, pairId)) {
                emit(LocalResource.Error<String>("$errorMessage: row $pairId is already gone"))
                return@flow
            }
            emit(LocalResource.Success(successMessage))
            if (ytPlaylistId == null) return@flow
            if (copyRank != null) {
                removeCopyFromYouTube(ytPlaylistId, song.videoId, copyRank)
                    .onSuccess { emit(LocalResource.Success(successMessage)) }
                    .onFailure { emit(LocalResource.Error<String>("$errorMessage: ${it.message}")) }
                return@flow
            }
            val entry = findSetVideoId(song.videoId, ytPlaylistId)
            val setVideoId = entry?.setVideoId
            if (entry != null && setVideoId != null) {
                youTube
                    .removeItemYouTubePlaylist(ytPlaylistId, song.videoId, setVideoId)
                    .onSuccess {
                        // Nothing else ever deletes from set_video_id: a row left behind for an
                        // entry YouTube no longer has would be sent again on the next lookup.
                        // A legacy "" row is kept, since it may hold another playlist's entry
                        // that the other playlist still falls back to.
                        if (entry.youtubePlaylistId.isNotEmpty()) {
                            localDataSource.deleteSetVideoId(entry.videoId, entry.youtubePlaylistId)
                        }
                        emit(LocalResource.Success(successMessage))
                    }.onFailure {
                        emit(LocalResource.Error<String>("$errorMessage: ${it.message}"))
                    }
            } else {
                emit(LocalResource.Error<String>("$errorMessage: SetVideoId is null"))
            }
        }.flowOn(Dispatchers.IO)

    /**
     * Removes the [rank]-th copy (0-based, playlist order) of [videoId] from the YouTube playlist.
     * Every copy has its own setVideoId but set_video_id stores one per song (the last one written),
     * so the copies are read from YouTube itself, in YouTube's order, which local order follows: an
     * import lays rows out in that order and moves in a linked playlist are sent to YouTube. The
     * stored row then points at a copy still there, so the next removal finds it; it goes with the
     * last copy.
     */
    private suspend fun removeCopyFromYouTube(
        ytPlaylistId: String,
        videoId: String,
        rank: Int,
    ): Result<Unit> =
        runCatching {
            val copies =
                youTube
                    .getYouTubePlaylistFullTracksWithSetVideoId(ytPlaylistId)
                    .getOrThrow()
                    .filter { it.first.id == videoId }
                    .map { it.second }
            val target = copies.getOrNull(rank) ?: copies.lastOrNull() ?: error("not in the YouTube playlist")
            youTube.removeItemYouTubePlaylist(ytPlaylistId, videoId, target).getOrThrow()
            val stored = findSetVideoId(videoId, ytPlaylistId)
            val left = copies.toMutableList().apply { remove(target) }
            if (left.isNotEmpty()) {
                localDataSource.insertSetVideoId(
                    SetVideoIdEntity(
                        videoId = videoId,
                        setVideoId = left.first(),
                        youtubePlaylistId = stored?.youtubePlaylistId?.takeIf { it.isNotEmpty() } ?: ytPlaylistId.removePrefix("VL"),
                    ),
                )
            } else if (stored != null && stored.youtubePlaylistId.isNotEmpty()) {
                localDataSource.deleteSetVideoId(videoId, stored.youtubePlaylistId)
            }
        }

    /**
     * The stored entry of [videoId] in the YouTube playlist [youtubePlaylistId], matched with and
     * without the "VL" browse prefix since both spellings are stored.
     *
     * Rows written before the playlist id was recorded carry "". Such a row is used only when no row
     * names this playlist; it is the row every lookup returned first before, so old data with nothing
     * better resolves exactly as it used to.
     */
    private suspend fun findSetVideoId(
        videoId: String,
        youtubePlaylistId: String,
    ): SetVideoIdEntity? {
        val bareId = youtubePlaylistId.removePrefix("VL")
        return localDataSource.getSetVideoId(videoId, listOf(bareId, "VL$bareId"))
            ?: localDataSource.getSetVideoId(videoId, listOf(""))
    }

    override fun getSuggestionsTrackForPlaylist(id: Long): Flow<LocalResource<Pair<String?, List<Track>>>> =
        flow {
            val localPlaylist = localDataSource.getLocalPlaylist(id) ?: return@flow
            val ytPlaylistId = localPlaylist.youtubePlaylistId ?: return@flow

            youTube
                .getSuggestionsTrackForPlaylist(ytPlaylistId)
                .onSuccess { data ->
                    val listSongItem = data?.second?.map { it.toTrack() }
                    if (data != null && !listSongItem.isNullOrEmpty()) {
                        emit(
                            LocalResource.Success(
                                Pair(
                                    data.first,
                                    listSongItem,
                                ),
                            ),
                        )
                    } else {
                        emit(LocalResource.Error("List suggestions is null"))
                    }
                }.onFailure { e ->
                    e.printStackTrace()
                    emit(LocalResource.Error(e.message ?: "Error"))
                }
        }

    override fun reloadSuggestionPlaylist(reloadParams: String): Flow<LocalResource<Pair<String?, List<Track>>>> =
        flow {
            runCatching {
                emit(LocalResource.Loading())
                youTube
                    .customQuery(browseId = "", continuation = reloadParams, setLogin = true)
                    .onSuccess { values ->
                        val data = values.continuationContents?.musicShelfContinuation?.contents
                        val dataResult:
                            ArrayList<SearchResponse.ContinuationContents.MusicShelfContinuation.Content> =
                            arrayListOf()
                        if (!data.isNullOrEmpty()) {
                            dataResult.addAll(data)
                        }
                        val reloadParamsNew =
                            values.continuationContents
                                ?.musicShelfContinuation
                                ?.continuations
                                ?.get(
                                    0,
                                )?.reloadContinuationData
                                ?.continuation
                        if (dataResult.isNotEmpty()) {
                            val listTrack: ArrayList<Track> = arrayListOf()
                            dataResult.forEach {
                                listTrack.add(
                                    (
                                        SearchPage.toYTItem(
                                            it.musicResponsiveListItemRenderer,
                                        ) as SongItem
                                    ).toTrack(),
                                )
                            }
                            emit(LocalResource.Success(Pair(reloadParamsNew, listTrack.toList())))
                        } else {
                            emit(LocalResource.Error("Empty data"))
                        }
                    }.onFailure { exception ->
                        exception.printStackTrace()
                        emit(LocalResource.Error(exception.message ?: "Error"))
                    }
            }
        }.flowOn(Dispatchers.IO)

    override fun getYouTubeSetVideoId(youtubePlaylistId: String): Flow<List<SetVideoIdEntity>> =
        flow {
            runCatching {
                var id = ""
                if (!youtubePlaylistId.startsWith("VL")) {
                    id += "VL$youtubePlaylistId"
                } else {
                    id += youtubePlaylistId
                }
                Logger.d("Repository", "playlist id: $id")
                youTube
                    .customQuery(browseId = id, setLogin = true)
                    .onSuccess { result ->
                        val listContent: ArrayList<SongItem> = arrayListOf()
                        val data: List<MusicShelfRenderer.Content>? =
                            result.contents
                                ?.singleColumnBrowseResultsRenderer
                                ?.tabs
                                ?.get(
                                    0,
                                )?.tabRenderer
                                ?.content
                                ?.sectionListRenderer
                                ?.contents
                                ?.get(
                                    0,
                                )?.musicPlaylistShelfRenderer
                                ?.contents
                        var continueParam =
                            result.getPlaylistContinuation()
                        var count = 0
                        Logger.d("Repository", "playlist data: ${listContent.size}")
                        Logger.d("Repository", "continueParam: $continueParam")
                        while (continueParam != null) {
                            youTube
                                .customQuery(
                                    browseId = "",
                                    continuation = continueParam,
                                    setLogin = true,
                                ).onSuccess { values ->
                                    Logger.d("getPlaylistData", "continue: $continueParam")
                                    Logger.d(
                                        "getPlaylistData",
                                        "values: ${values.onResponseReceivedActions}",
                                    )
                                    val dataMore: List<SongItem> =
                                        values.onResponseReceivedActions
                                            ?.firstOrNull()
                                            ?.appendContinuationItemsAction
                                            ?.continuationItems
                                            ?.apply {
                                                Logger.w("getPlaylistData", "dataMore: ${this.size}")
                                            }?.mapNotNull {
                                                NextPage.fromMusicResponsiveListItemRenderer(
                                                    it.musicResponsiveListItemRenderer ?: return@mapNotNull null,
                                                )
                                            } ?: emptyList()
                                    listContent.addAll(dataMore)
                                    continueParam =
                                        values.getPlaylistContinuation()
                                    count++
                                }.onFailure {
                                    Logger.e("Continue", "Error: ${it.message}")
                                    continueParam = null
                                    count++
                                }
                        }
                        Logger.d("Repository", "playlist final data: ${listContent.size}")
                        parseSetVideoId(youtubePlaylistId, data ?: emptyList()).let { playlist ->
                            playlist.forEach { item ->
                                localDataSource.insertSetVideoId(item)
                            }
                            listContent.forEach { item ->
                                localDataSource.insertSetVideoId(
                                    SetVideoIdEntity(
                                        videoId = item.id,
                                        setVideoId = item.setVideoId,
                                        youtubePlaylistId = youtubePlaylistId,
                                    ),
                                )
                            }
                            emit(playlist)
                        }
                    }.onFailure { e ->
                        e.printStackTrace()
                        emit(emptyList())
                    }
            }
        }.flowOn(Dispatchers.IO)

    override fun addYouTubePlaylistItem(
        youtubePlaylistId: String,
        videoId: String,
    ): Flow<LocalResource<String>> =
        flow {
            emit(LocalResource.Loading())
            youTube
                .addPlaylistItem(youtubePlaylistId.verifyYouTubePlaylistId(), videoId)
                .onSuccess {
                    if (it.playlistEditResults.isNotEmpty()) {
                        for (playlistEditResult in it.playlistEditResults) {
                            localDataSource.insertSetVideoId(
                                SetVideoIdEntity(
                                    videoId = playlistEditResult.playlistEditVideoAddedResultData.videoId,
                                    setVideoId = playlistEditResult.playlistEditVideoAddedResultData.setVideoId,
                                    youtubePlaylistId = youtubePlaylistId.removePrefix("VL"),
                                ),
                            )
                        }
                        emit(LocalResource.Success(it.status))
                    } else {
                        emit(LocalResource.Error("FAILED"))
                    }
                }.onFailure {
                    emit(LocalResource.Error("FAILED"))
                }
        }.flowOn(Dispatchers.IO)

    override suspend fun insertPairSongLocalPlaylist(pairSongLocalPlaylist: PairSongLocalPlaylist) =
        withContext(Dispatchers.IO) {
            localDataSource.insertPairSongLocalPlaylist(pairSongLocalPlaylist)
        }

    override fun getPlaylistPairSongByRowIds(
        playlistId: Long,
        rowIds: List<Int>,
    ): Flow<List<PairSongLocalPlaylist>?> =
        flow {
            // SQL hands the rows back in table order, which is how a shuffle used to come out as
            // one random song and then the playlist from the top (#2520).
            val rank = rowIds.withIndex().associate { (index, id) -> id to index }
            emit(localDataSource.getPlaylistPairSongByRowIds(playlistId, rowIds).sortedBy { rank[it.id] })
        }.flowOn(Dispatchers.IO)

    override suspend fun getPlaylistRows(playlistId: Long): List<PairSongLocalPlaylist> =
        withContext(Dispatchers.IO) { localDataSource.getAllPlaylistPairSongByPosition(playlistId) }

    override fun getPlaylistPairSongByOffset(
        playlistId: Long,
        offset: Int,
        filterState: FilterState,
    ): Flow<List<PairSongLocalPlaylist>?> =
        flow {
            emit(localDataSource.getPlaylistPairSongByOffset(playlistId, offset, filterState))
        }.flowOn(Dispatchers.IO)

    override fun getPlaylistPairSongByTime(
        playlistId: Long,
        filterState: FilterState,
        localDateTime: LocalDateTime,
    ): Flow<List<PairSongLocalPlaylist>?> =
        flow {
            emit(
                localDataSource.getPlaylistPairSongByTime(
                    playlistId,
                    filterState,
                    localDateTime,
                ),
            )
        }.flowOn(Dispatchers.IO)

    override fun getPlaylistPairOfSong(
        playlistId: Long,
        videoId: String,
    ): Flow<PairSongLocalPlaylist?> =
        flow {
            emit(
                localDataSource.getPlaylistPairOfSong(
                    videoId,
                    playlistId,
                ),
            )
        }.flowOn(Dispatchers.IO)

    override fun changePositionOfSongInPlaylist(
        playlistId: Long,
        videoId: String,
        newPosition: Int,
    ): Flow<String> =
        flow {
            localDataSource.editPositionOfSongInPlaylist(
                playlistId,
                videoId,
                newPosition,
            )
            delay(100)
            emit("Position updated")
        }.flowOn(Dispatchers.IO)

    /**
     * Move a song within a synced playlist.
     * 1. Resolve setVideoIds for the moved item and its new successor from the local DB
     * 2. Call YouTube API (ACTION_MOVE_VIDEO_BEFORE) to reorder on YouTube
     * 3. Update local DB positions (shift items between from/to, then place the moved item)
     */
    override fun moveItemInSyncedPlaylist(
        playlistId: Long,
        fromIndex: Int,
        toIndex: Int,
    ): Flow<LocalResource<String>> =
        flow<LocalResource<String>> {
            if (fromIndex == toIndex) {
                emit(LocalResource.Success("No change"))
                return@flow
            }
            emit(LocalResource.Loading())

            val localPlaylist = localDataSource.getLocalPlaylist(playlistId) ?: run {
                emit(LocalResource.Error("Playlist not found"))
                return@flow
            }
            val ytPlaylistId = localPlaylist.youtubePlaylistId ?: run {
                emit(LocalResource.Error("Playlist is not synced with YouTube"))
                return@flow
            }

            // Get all pairs ordered by position to resolve indexes
            val allPairs = localDataSource.getAllPlaylistPairSongByPosition(playlistId)
            if (fromIndex >= allPairs.size || toIndex >= allPairs.size) {
                emit(LocalResource.Error("Index out of bounds"))
                return@flow
            }

            val movedPair = allPairs[fromIndex]
            val movedVideoId = movedPair.songId

            // Resolve setVideoId of the moved item
            val movedSetVideoIdEntity = findSetVideoId(movedVideoId, ytPlaylistId)
            val movedSetVideoId = movedSetVideoIdEntity?.setVideoId ?: run {
                emit(LocalResource.Error("SetVideoId not found for moved item: $movedVideoId"))
                return@flow
            }

            // Resolve the successor (the item that should come AFTER the moved item)
            // If moving down (fromIndex < toIndex): successor is the item at toIndex + 1 (if exists)
            // If moving up (fromIndex > toIndex): successor is the item at toIndex
            val successorVideoId: String? = if (fromIndex < toIndex) {
                // Moving down: after removal, the successor is at toIndex + 1 in original list
                allPairs.getOrNull(toIndex + 1)?.songId // null: move to end
            } else {
                // Moving up: successor is the item currently at toIndex
                allPairs[toIndex].songId
            }
            // A successor that exists but has no setVideoId must not be sent as null: YouTube reads
            // a missing successor as "move to the end", so the song would land at the end on YouTube
            // while the app shows it where the user dropped it.
            val successorSetVideoId: String? =
                successorVideoId?.let { videoId ->
                    findSetVideoId(videoId, ytPlaylistId)?.setVideoId ?: run {
                        emit(LocalResource.Error("SetVideoId not found for successor item: $videoId"))
                        return@flow
                    }
                }

            // Step 1: Call YouTube API
            youTube
                .movePlaylistItem(
                    playlistId = ytPlaylistId,
                    setVideoId = movedSetVideoId,
                    movedSetVideoIdSuccessor = successorSetVideoId,
                ).onSuccess {
                    Logger.d(TAG, "moveItemInSyncedPlaylist: YouTube API success, status=$it")
                }.onFailure { e ->
                    Logger.e(TAG, "moveItemInSyncedPlaylist: YouTube API failed: ${e.message}")
                    emit(LocalResource.Error("Failed to reorder on YouTube: ${e.message}"))
                    return@flow
                }

            // Step 2: Update local DB positions — read, shift and place as one transaction. The API
            // call above stays outside it: a DB lock must never be held while waiting on the network.
            if (!localDataSource.moveSongInPlaylist(playlistId, fromIndex, toIndex)) {
                emit(LocalResource.Error("Index out of bounds"))
                return@flow
            }

            emit(LocalResource.Success("Position updated"))
        }.flowOn(Dispatchers.IO)

    /**
     * Move a song within an unsynced local playlist.
     * Same position bookkeeping as [moveItemInSyncedPlaylist], without the YouTube API call:
     * shift the items between from/to by one, then place the moved item at the target position.
     */
    override fun moveItemInLocalPlaylist(
        playlistId: Long,
        fromIndex: Int,
        toIndex: Int,
    ): Flow<LocalResource<String>> =
        flow<LocalResource<String>> {
            if (fromIndex == toIndex) {
                emit(LocalResource.Success("No change"))
                return@flow
            }
            emit(LocalResource.Loading())

            if (!localDataSource.moveSongInPlaylist(playlistId, fromIndex, toIndex)) {
                emit(LocalResource.Error("Index out of bounds"))
                return@flow
            }

            emit(LocalResource.Success("Position updated"))
        }.flowOn(Dispatchers.IO)
}