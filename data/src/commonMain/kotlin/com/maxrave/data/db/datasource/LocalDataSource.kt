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

package com.maxrave.data.db.datasource

import com.maxrave.domain.data.model.genre.SongGenre
import com.maxrave.data.db.Converters
import DatabaseDao
import com.maxrave.data.db.MusicDatabase
import com.maxrave.data.librarysync.SyncChangeRecorder
import com.maxrave.data.librarysync.SyncKind
import com.maxrave.data.librarysync.newSyncId
import com.maxrave.domain.data.entities.AgentMemoryEntity
import com.maxrave.domain.data.entities.AlbumEntity
import com.maxrave.domain.data.entities.ArtistEntity
import com.maxrave.domain.data.entities.ArtistMotionEntity
import com.maxrave.domain.data.entities.AutoEqCurveEntity
import com.maxrave.domain.data.entities.AutoEqEntryEntity
import com.maxrave.domain.data.entities.AutoEqIndexMetaEntity
import com.maxrave.domain.data.entities.BlockedArtistEntity
import com.maxrave.domain.data.entities.BlockedSongEntity
import com.maxrave.domain.data.entities.DeletedLyricsEntity
import com.maxrave.domain.data.entities.EpisodeEntity
import com.maxrave.domain.data.entities.EqualizerOutputEntity
import com.maxrave.domain.data.entities.EqualizerPresetEntity
import com.maxrave.domain.data.entities.FollowedArtistSingleAndAlbum
import com.maxrave.domain.data.entities.GoogleAccountEntity
import com.maxrave.domain.data.entities.LocalPlaylistEntity
import com.maxrave.domain.data.entities.LyricsEntity
import com.maxrave.domain.data.entities.NewFormatEntity
import com.maxrave.domain.data.entities.NotificationEntity
import com.maxrave.domain.data.entities.PairSongLocalPlaylist
import com.maxrave.domain.data.entities.PlaybackPositionEntity
import com.maxrave.domain.data.entities.PlaylistEntity
import com.maxrave.domain.data.entities.PodcastsEntity
import com.maxrave.domain.data.entities.QueueEntity
import com.maxrave.domain.data.entities.CarPinnedPlaylistEntity
import com.maxrave.domain.data.entities.RecognizedSongEntity
import com.maxrave.domain.data.entities.SearchHistory
import com.maxrave.domain.data.entities.SetVideoIdEntity
import com.maxrave.domain.data.entities.SongEntity
import com.maxrave.domain.data.entities.SongInfoEntity
import com.maxrave.domain.data.entities.SpeedDialPinEntity
import com.maxrave.domain.data.entities.TranslatedLyricsEntity
import com.maxrave.domain.data.entities.YourYouTubePlaylistList
import com.maxrave.domain.data.player.LiveStreamRegistry
import com.maxrave.domain.extension.now
import com.maxrave.domain.utils.FilterState
import com.maxrave.domain.utils.isLive
import kotlinx.datetime.LocalDateTime
import com.maxrave.domain.data.entities.PendingDownloadEntity
import com.maxrave.domain.data.entities.WatchDeviceEntity
import com.maxrave.domain.data.entities.WatchItemEntity

/** SQLite caps bind parameters per statement; stay well under it when deleting in bulk. */
private const val DELETE_BATCH_SIZE = 400

/**
 * The album name older builds stored when they could not find a real one.
 *
 * The playlist parser used to take the album's browse id out of the row's context menu, which
 * carries an id but no title, and filled the name in with this literal string. It then travelled
 * out to MediaSession metadata, where external scrobblers read it. The parser no longer does this,
 * but roughly half the rows already in users' databases still hold it — see [LocalDataSource.insertSong].
 */
private const val PLACEHOLDER_ALBUM_NAME = "Album"

internal class LocalDataSource(
    private val databaseDao: DatabaseDao,
    private val musicDatabase: MusicDatabase,
    // Every write to an item library sync carries also tells this, which notes it only while paired.
    private val syncRecorder: SyncChangeRecorder,
) {
    suspend fun checkpoint() = databaseDao.checkpoint()

    /** Goes through the database rather than the DAO — see [MusicDatabase.vacuum]. */
    suspend fun vacuum() = musicDatabase.vacuum()

    suspend fun getAllRecentData() = databaseDao.getAllRecentData()

    suspend fun getAllDownloadedPlaylist() = databaseDao.getAllDownloadedPlaylist()

    suspend fun getAllDownloadingPlaylist() = databaseDao.getAllDownloadingPlaylist()

    suspend fun getSearchHistory() = databaseDao.getSearchHistory()

    suspend fun deleteSearchHistory() = databaseDao.deleteSearchHistory()

    suspend fun insertSearchHistory(searchHistory: SearchHistory) = databaseDao.insertSearchHistory(searchHistory)

    suspend fun getAllSongs(limit: Int) = databaseDao.getAllSongs(limit)

    suspend fun getSongByListVideoId(
        primaryKeyList: List<String>,
        offset: Int,
    ) = databaseDao.getSongByListVideoId(primaryKeyList, offset)

    suspend fun getCanvasSong(max: Int) = databaseDao.getCanvasSong(max)

    /** In parts, since the query answers 1000 songs at most. */
    suspend fun getSongByListVideoIdFull(primaryKeyList: List<String>): List<SongEntity> =
        primaryKeyList.distinct().chunked(1000).flatMap { databaseDao.getSongByListVideoIdFull(it) }

    suspend fun getDownloadedSongs(
        limit: Int,
        offset: Int,
    ) = databaseDao.getDownloadedSongs(
        limit,
        offset,
    )

    fun getDownloadedVideoIdListFromListVideoIdAsFlow(listVideoId: List<String>) = databaseDao.getDownloadedVideoIdByListVideoId(listVideoId)

    suspend fun getDownloadingSongs(
        limit: Int,
        offset: Int,
    ) = databaseDao.getDownloadingSongs(
        limit,
        offset,
    )

    // ===== Clear listening history + drop orphaned songs =====

    suspend fun deleteAllPlaybackEvents() = databaseDao.deleteAllPlaybackEvents()

    suspend fun deleteUnfollowedArtists() = databaseDao.deleteUnfollowedArtists()

    suspend fun deleteOrphanedArtistMotion() = databaseDao.deleteOrphanedArtistMotion()

    suspend fun deleteNotificationsOfUnfollowedArtists() = databaseDao.deleteNotificationsOfUnfollowedArtists()

    suspend fun deleteFollowedArtistReleasesOfUnfollowedArtists() = databaseDao.deleteFollowedArtistReleasesOfUnfollowedArtists()

    suspend fun deleteUnfavoritedPodcasts() = databaseDao.deleteUnfavoritedPodcasts()

    suspend fun deleteUnreferencedAlbums() = databaseDao.deleteUnreferencedAlbums()

    suspend fun deleteUnreferencedPlaylists() = databaseDao.deleteUnreferencedPlaylists()

    suspend fun getOrphanedSongIds() = databaseDao.getOrphanedSongIds()

    /**
     * Drop the songs and everything that only existed to describe them.
     *
     * Batched because SQLite limits how many bind parameters a single statement may carry, and this
     * can run over a library with thousands of stale rows.
     *
     * @return how many songs were actually deleted, which can be fewer than were asked for — the
     * delete re-checks the orphan conditions, so anything the user touched in the meantime survives.
     */
    suspend fun deleteSongsAndRelatedData(videoIds: List<String>): Int =
        videoIds.chunked(DELETE_BATCH_SIZE).sumOf { batch ->
            // Songs first, so the follow-up deletes can tell which ids really went.
            val deleted = databaseDao.deleteSongsByIds(batch)
            databaseDao.deleteLyricsByIds(batch)
            databaseDao.deleteTranslatedLyricsByIds(batch)
            databaseDao.deleteNewFormatsByIds(batch)
            databaseDao.deleteSongInfoByIds(batch)
            deleted
        }

    /**
     * The same four tables again, but for rows whose song is already gone.
     *
     * [deleteSongsAndRelatedData] can only reach the ids it was handed, so these have been piling up
     * since long before this sweep existed. Unbatched on purpose — the statements bind nothing.
     *
     * @return how many rows went, across all four tables.
     */
    suspend fun deleteStaleSongSatellites(): Int =
        databaseDao.deleteStaleNewFormats() +
            databaseDao.deleteStaleLyrics() +
            databaseDao.deleteStaleTranslatedLyrics() +
            databaseDao.deleteStaleSongInfo()

    suspend fun getLikedSongs(
        limit: Int,
        offset: Int,
    ) = databaseDao.getLikedSongs(
        limit,
        offset,
    )

    fun getLikedSongsByArtist(channelId: String) = databaseDao.getLikedSongsByArtist(channelId)

    suspend fun getSong(videoId: String) = databaseDao.getSong(videoId)

    suspend fun getSongPlaysSince(from: LocalDateTime) = databaseDao.getSongPlaysSince(from)

    suspend fun getSongsByCategory(category: String) = databaseDao.getSongsByCategory(category)

    suspend fun updateSongCategory(
        videoId: String,
        category: String?,
    ) = databaseDao.updateSongCategory(category, videoId)

    suspend fun clearCategoryFromNotDownloaded(category: String) = databaseDao.clearCategoryFromNotDownloaded(category)

    suspend fun clearCategoryFromLiked(category: String) = databaseDao.clearCategoryFromLiked(category)

    fun getSongAsFlow(videoId: String) = databaseDao.getSongAsFlow(videoId)

    suspend fun updateSongGenres(
        videoId: String,
        genres: List<SongGenre>,
    ) = databaseDao.updateSongGenres(videoId, genres)

    /**
     * Every path that stores a track funnels through here — playback, playlist browsing, the
     * now-playing sheet, local playlist edits — which is why the self-repair below lives at this
     * level rather than at any one caller.
     *
     * The insert itself is IGNORE, so a track already in the database keeps whatever it was first
     * written with. That is usually right, but it also means a row saved with the old "Album"
     * placeholder can never learn its real album name, however many times it is seen again.
     *
     * Room returns -1 when IGNORE drops the row, which tells us the track already exists without
     * spending a read to ask. Only then, and only when this copy actually carries a real name, do
     * we let the database decide whether the stored row is stale — the WHERE clause in
     * [DatabaseDao.refreshAlbumIfPlaceholder] is what guarantees good data is never overwritten.
     *
     * The artist list is refreshed the same way. Rows written before the parser split the subtitle
     * column on " • " kept its trailing groups too, so the album name and the view count were
     * stored as extra artists ("JENNIE", "13M plays") and travelled out to MediaSession metadata.
     */
    suspend fun insertSong(song: SongEntity): Long {
        val rowId = databaseDao.insertSong(song)
        if (rowId == -1L) {
            val albumName = song.albumName
            if (!albumName.isNullOrBlank() && albumName != PLACEHOLDER_ALBUM_NAME) {
                databaseDao.refreshAlbumIfPlaceholder(
                    videoId = song.videoId,
                    albumName = albumName,
                    albumId = song.albumId,
                )
            }
            val artistName = song.artistName
            if (!artistName.isNullOrEmpty()) {
                databaseDao.refreshArtists(
                    videoId = song.videoId,
                    artistName = artistName,
                    artistId = song.artistId,
                )
            }
        }
        // A row stored before its LIVE chip was seen learns it here, and so does one inserted just
        // after its stream resolved — resolution (a precache, say) cannot mark a row that does not
        // exist yet. Only raised, never cleared: a source that shows no chip has not said the
        // broadcast ended.
        if ((rowId == -1L && song.isLive) || (!song.isLive && LiveStreamRegistry.isLive(song.videoId))) {
            databaseDao.markSongLive(song.videoId)
        }
        return rowId
    }

    /** Written from stream resolution, the one source that can also say a broadcast has ended. */
    suspend fun updateSongLiveStatus(
        videoId: String,
        isLive: Boolean,
    ) = if (isLive) databaseDao.markSongLive(videoId) else databaseDao.unmarkSongLive(videoId)

    /**
     * Batch counterpart of [insertSong], used by the importer.
     *
     * The IGNORE-and-self-repair policy above lives inside the DAO method here, because the
     * transaction has to wrap the whole batch and only a DAO method can be `@Transaction`.
     */
    suspend fun insertSongs(songs: List<SongEntity>) = databaseDao.insertSongs(songs)

    suspend fun updateThumbnailsSongEntity(
        thumbnail: String,
        videoId: String,
    ) = databaseDao.updateThumbnailsSongEntity(thumbnail, videoId)

    suspend fun updateVideoTypeSongEntity(
        videoType: String,
        videoId: String,
    ) = databaseDao.updateVideoTypeSongEntity(videoType, videoId)

    suspend fun updateSongLikeStatus(
        likeStatus: String,
        videoId: String,
    ) = databaseDao.updateSongLikeStatus(likeStatus, videoId)

    suspend fun updateListenCount(videoId: String) = databaseDao.updateTotalPlayTime(videoId)

    suspend fun resetTotalPlayTime(videoId: String) = databaseDao.resetTotalPlayTime(videoId)

    suspend fun updateCanvasUrl(
        videoId: String,
        canvasUrl: String,
    ) = databaseDao.updateCanvasUrl(videoId, canvasUrl)

    suspend fun updateCanvasThumbUrl(
        videoId: String,
        canvasThumbUrl: String,
    ) = databaseDao.updateCanvasThumbUrl(videoId, canvasThumbUrl)

    suspend fun updateLiked(
        liked: Int,
        videoId: String,
    ) {
        databaseDao.updateLiked(liked, videoId)
        syncRecorder.flag(SyncKind.SONG_LIKE, videoId, liked == 1)
    }

    suspend fun updateDurationSeconds(
        durationSeconds: Int,
        videoId: String,
    ) = databaseDao.updateDurationSeconds(durationSeconds, videoId)

    suspend fun updateSongInLibrary(
        inLibrary: LocalDateTime,
        videoId: String,
    ) = databaseDao.updateSongInLibrary(inLibrary, videoId)

    fun getMostPlayedSongs() = databaseDao.getMostPlayedSongs()

    fun countLikedSongs() = databaseDao.countLikedSongs()

    fun getLikedSongThumbnails(limit: Int) = databaseDao.getLikedSongThumbnails(limit)

    fun countDownloadedSongs() = databaseDao.countDownloadedSongs()

    fun getDownloadedSongThumbnails(limit: Int) = databaseDao.getDownloadedSongThumbnails(limit)

    fun getDownloadCovers() = databaseDao.getDownloadCovers()

    fun countFollowedArtists() = databaseDao.countFollowedArtists()

    fun getFollowedArtistThumbnails(limit: Int) = databaseDao.getFollowedArtistThumbnails(limit)

    suspend fun updateDownloadState(
        downloadState: Int,
        videoId: String,
    ) = databaseDao.updateDownloadState(downloadState, videoId)

    suspend fun getAllArtists(limit: Int) = databaseDao.getAllArtists(limit)

    suspend fun insertArtist(artist: ArtistEntity) = databaseDao.insertArtist(artist)

    suspend fun updateArtistImage(
        channelId: String,
        thumbnails: String,
    ) = databaseDao.updateArtistImage(channelId, thumbnails)

    suspend fun updateArtistNameLogo(
        channelId: String,
        nameLogoUrl: String?,
        nameLogoColor: String?,
    ) = databaseDao.updateArtistNameLogo(channelId, nameLogoUrl, nameLogoColor)

    suspend fun getArtistMotion(channelId: String) = databaseDao.getArtistMotion(channelId)

    suspend fun upsertArtistMotion(motion: ArtistMotionEntity) = databaseDao.upsertArtistMotion(motion)

    suspend fun updateFollowed(
        followed: Int,
        channelId: String,
    ) {
        databaseDao.updateFollowed(followed, channelId)
        syncRecorder.flag(SyncKind.ARTIST_FOLLOW, channelId, followed == 1)
    }

    suspend fun getArtist(channelId: String) = databaseDao.getArtist(channelId)

    suspend fun getFollowedArtists(
        limit: Int,
        offset: Int,
    ) = databaseDao.getFollowedArtists(
        limit,
        offset,
    )

    suspend fun updateArtistInLibrary(
        inLibrary: LocalDateTime,
        channelId: String,
    ) = databaseDao.updateArtistInLibrary(inLibrary, channelId)

    suspend fun getAllAlbums(limit: Int) = databaseDao.getAllAlbums(limit)

    suspend fun insertAlbum(album: AlbumEntity) = databaseDao.insertAlbum(album)

    suspend fun updateAlbumLiked(
        liked: Int,
        albumId: String,
    ) {
        databaseDao.updateAlbumLiked(liked, albumId)
        syncRecorder.flag(SyncKind.ALBUM_LIKE, albumId, liked == 1)
    }

    suspend fun getAlbum(albumId: String) = databaseDao.getAlbum(albumId)

    suspend fun getAlbumByPlaylist(playlistId: String) = databaseDao.getAlbumByPlaylist(playlistId)

    fun getAlbumAsFlow(albumId: String) = databaseDao.getAlbumAsFlow(albumId)

    suspend fun getLikedAlbums(
        limit: Int,
        offset: Int,
    ) = databaseDao.getLikedAlbums(
        limit,
        offset,
    )

    suspend fun updateAlbumInLibrary(
        inLibrary: LocalDateTime,
        albumId: String,
    ) = databaseDao.updateAlbumInLibrary(inLibrary, albumId)

    suspend fun updateAlbumDownloadState(
        downloadState: Int,
        albumId: String,
    ) = databaseDao.updateAlbumDownloadState(downloadState, albumId)

    suspend fun getAllPlaylists(limit: Int) = databaseDao.getAllPlaylists(limit)

    suspend fun insertPlaylist(playlist: PlaylistEntity) = databaseDao.insertPlaylist(playlist)

    suspend fun insertAndReplacePlaylist(playlist: PlaylistEntity) = databaseDao.insertAndReplacePlaylist(playlist)

    suspend fun insertRadioPlaylist(playlist: PlaylistEntity) = databaseDao.insertRadioPlaylist(playlist)

    suspend fun updatePlaylistLiked(
        liked: Int,
        playlistId: String,
    ) {
        databaseDao.updatePlaylistLiked(liked, playlistId)
        syncRecorder.flag(SyncKind.PLAYLIST_LIKE, playlistId, liked == 1)
    }

    suspend fun getPlaylist(playlistId: String) = databaseDao.getPlaylist(playlistId)

    suspend fun getLikedPlaylists(
        limit: Int,
        offset: Int,
    ) = databaseDao.getLikedPlaylists(
        limit,
        offset,
    )

    suspend fun updatePlaylistInLibrary(
        inLibrary: LocalDateTime,
        playlistId: String,
    ) = databaseDao.updatePlaylistInLibrary(inLibrary, playlistId)

    suspend fun updatePlaylistDownloadState(
        downloadState: Int,
        playlistId: String,
    ) = databaseDao.updatePlaylistDownloadState(downloadState, playlistId)

    suspend fun getDownloadedPlaylists(
        limit: Int,
        offset: Int,
    ) = databaseDao.getDownloadedPlaylists(limit, offset)

    suspend fun getDownloadingPlaylists(
        limit: Int,
        offset: Int,
    ) = databaseDao.getDownloadingPlaylists(limit, offset)

    /** True when the playlist was still downloaded and its song list was written. */
    suspend fun updateDownloadedPlaylistTracks(
        playlistId: String,
        tracks: List<String>,
    ): Boolean = databaseDao.updateDownloadedPlaylistTracks(playlistId, Converters().fromArrayList(tracks).orEmpty(), tracks.size) > 0

    suspend fun getAllLocalPlaylists(
        limit: Int,
        offset: Int,
    ) = databaseDao.getAllLocalPlaylists(
        limit,
        offset,
    )

    suspend fun getAllDownloadingLocalPlaylists(
        limit: Int,
        offset: Int,
    ) = databaseDao.getAllDownloadingLocalPlaylists(
        limit,
        offset,
    )

    suspend fun getLocalPlaylist(id: Long) = databaseDao.getLocalPlaylist(id)

    // Every new playlist gets its library-sync identity at birth; see LocalPlaylistEntity.syncId.
    suspend fun insertLocalPlaylist(localPlaylist: LocalPlaylistEntity): Long {
        val id = databaseDao.insertLocalPlaylist(localPlaylist.withSyncId())
        if (id != -1L) syncRecorder.playlistMeta(id)
        return id
    }

    suspend fun insertLocalPlaylistWithTracks(
        localPlaylist: LocalPlaylistEntity,
        videoIds: List<String>,
    ): Long {
        val id = databaseDao.insertLocalPlaylistWithTracks(localPlaylist.withSyncId(), videoIds)
        if (id != -1L) {
            syncRecorder.playlistMeta(id)
            videoIds.distinct().forEach { syncRecorder.playlistTrack(id, it, inPlaylist = true) }
        }
        return id
    }

    suspend fun deleteLocalPlaylist(id: Long) {
        // Read first: once the row is gone there is no syncId left to tell the other device.
        val syncId = if (syncRecorder.active()) databaseDao.getLocalPlaylist(id)?.syncId else null
        databaseDao.deleteLocalPlaylist(id)
        syncId?.let { syncRecorder.playlistDeleted(it) }
    }

    suspend fun deleteLocalPlaylistNamed(
        id: Long,
        title: String,
    ): Boolean {
        val deleted = databaseDao.deleteLocalPlaylistNamed(id, title) ?: return false
        if (syncRecorder.active()) deleted.syncId?.let { syncRecorder.playlistDeleted(it) }
        return true
    }

    suspend fun updateLocalPlaylistTitle(
        title: String,
        id: Long,
    ) {
        databaseDao.updateLocalPlaylistTitle(title, id)
        syncRecorder.playlistMeta(id)
    }

    suspend fun updateLocalPlaylistThumbnail(
        thumbnail: String,
        id: Long,
    ) {
        databaseDao.updateLocalPlaylistThumbnail(thumbnail, id)
        syncRecorder.playlistMeta(id)
    }

    private fun LocalPlaylistEntity.withSyncId() = if (syncId == null) copy(syncId = newSyncId()) else this

    suspend fun updateLocalPlaylistTracks(
        tracks: List<String>,
        id: Long,
    ) = databaseDao.updateLocalPlaylistTracks(tracks, id)

    suspend fun updateLocalPlaylistInLibrary(
        inLibrary: LocalDateTime,
        id: Long,
    ) = databaseDao.updateLocalPlaylistInLibrary(inLibrary, id)

    suspend fun updateLocalPlaylistDownloadState(
        downloadState: Int,
        id: Long,
    ) = databaseDao.updateLocalPlaylistDownloadState(downloadState, id)

    suspend fun getDownloadedLocalPlaylists(
        limit: Int,
        offset: Int,
    ) = databaseDao.getDownloadedLocalPlaylists(
        limit,
        offset,
    )

    suspend fun updateLocalPlaylistYouTubePlaylistId(
        id: Long,
        ytId: String?,
    ) {
        databaseDao.updateLocalPlaylistYouTubePlaylistId(id, ytId)
        syncRecorder.playlistWhole(id)
    }

    suspend fun updateLocalPlaylistYouTubePlaylistSyncState(
        id: Long,
        syncState: Int,
    ) = databaseDao.updateLocalPlaylistYouTubePlaylistSyncState(id, syncState)

    fun getDownloadStateFlowOfLocalPlaylist(id: Long) = databaseDao.getDownloadStateFlowOfLocalPlaylist(id)

    fun getListTracksFlowOfLocalPlaylist(id: Long) = databaseDao.getListTracksFlowOfLocalPlaylist(id)

    suspend fun getSavedLyrics(videoId: String) = databaseDao.getLyrics(videoId)

    suspend fun insertLyrics(lyrics: LyricsEntity) = databaseDao.insertLyrics(lyrics)

    suspend fun clearPickedLyrics(videoId: String) = databaseDao.clearPickedLyrics(videoId)

    suspend fun deleteLyrics(videoId: String) = databaseDao.deleteLyrics(videoId)

    suspend fun deleteTranslatedLyrics(videoId: String) = databaseDao.deleteTranslatedLyrics(videoId)

    suspend fun insertDeletedLyrics(deletedLyrics: DeletedLyricsEntity) = databaseDao.insertDeletedLyrics(deletedLyrics)

    suspend fun isLyricsDeleted(
        videoId: String,
        provider: String,
        lyricsId: String,
    ) = databaseDao.isLyricsDeleted(videoId, provider, lyricsId)

    fun getPendingDownloads() = databaseDao.getPendingDownloads()

    suspend fun getPendingDownloadsByReason(reason: Int) = databaseDao.getPendingDownloadsByReason(reason)

    suspend fun insertPendingDownload(download: PendingDownloadEntity) = databaseDao.insertPendingDownload(download)

    suspend fun deletePendingDownload(videoId: String) = databaseDao.deletePendingDownload(videoId)

    suspend fun deletePendingDownloadsByReason(reason: Int) = databaseDao.deletePendingDownloadsByReason(reason)

    suspend fun deleteAllPendingDownloads() = databaseDao.deleteAllPendingDownloads()

    fun getBlockedSongs() = databaseDao.getBlockedSongs()

    suspend fun insertBlockedSong(song: BlockedSongEntity) = databaseDao.insertBlockedSong(song)

    suspend fun deleteBlockedSong(videoId: String) = databaseDao.deleteBlockedSong(videoId)

    fun getBlockedArtists() = databaseDao.getBlockedArtists()

    suspend fun setArtistBlocked(
        artist: BlockedArtistEntity,
        blocked: Boolean,
    ) = databaseDao.setArtistBlocked(artist, blocked)

    fun getPlaybackPositions() = databaseDao.getPlaybackPositions()

    /** Saves [position] and drops all but the [limit] saved last. */
    suspend fun savePlaybackPosition(
        position: PlaybackPositionEntity,
        limit: Int,
    ) {
        databaseDao.insertPlaybackPosition(position)
        databaseDao.keepNewestPlaybackPositions(limit)
    }

    suspend fun deletePlaybackPosition(videoId: String) = databaseDao.deletePlaybackPosition(videoId)

    fun getCarPinnedPlaylists() = databaseDao.getCarPinnedPlaylists()

    suspend fun replaceCarPinnedPlaylists(playlists: List<CarPinnedPlaylistEntity>) = databaseDao.replaceCarPinnedPlaylists(playlists)

    fun getSpeedDialPins() = databaseDao.getSpeedDialPins()

    suspend fun insertSpeedDialPin(pin: SpeedDialPinEntity) = databaseDao.insertSpeedDialPin(pin)

    suspend fun deleteSpeedDialPin(pinKey: String) = databaseDao.deleteSpeedDialPin(pinKey)

    fun getWatchItemsAsFlow() = databaseDao.getWatchItemsAsFlow()

    suspend fun getWatchItems() = databaseDao.getWatchItems()

    suspend fun getWatchItem(key: String) = databaseDao.getWatchItem(key)

    suspend fun insertWatchItem(item: WatchItemEntity) = databaseDao.insertWatchItem(item)

    suspend fun deleteWatchItem(key: String) = databaseDao.deleteWatchItem(key)

    suspend fun updateWatchItemShown(
        key: String,
        shown: Boolean,
    ) = databaseDao.updateWatchItemShown(key, shown)

    suspend fun updateWatchItemDownload(
        key: String,
        download: Boolean,
        changedAt: Long,
    ) = databaseDao.updateWatchItemDownload(key, download, changedAt)

    suspend fun takeOverWatchItemDownload(
        key: String,
        download: Boolean,
        changedAt: Long,
    ): Boolean = databaseDao.takeOverWatchItemDownload(key, download, changedAt) > 0

    suspend fun followWatchItems(items: List<WatchItemEntity>) = databaseDao.followWatchItems(items)

    suspend fun updateWatchItemProgress(
        key: String,
        readyCount: Int,
        readyBytes: Long,
    ) = databaseDao.updateWatchItemProgress(key, readyCount, readyBytes)

    /**
     * Writes what a fresh lookup of [item] found; the user's choices and the watch's progress stay as they
     * are. Nothing is written when another number of most played songs was chosen meanwhile.
     */
    suspend fun updateWatchItemTracks(item: WatchItemEntity) =
        databaseDao.updateWatchItemTracks(item.itemKey, item.sourceId, item.title, item.subtitle, item.thumbnail, item.tracks, item.tracksAt)

    suspend fun orderWatchItems(keys: List<String>) = databaseDao.orderWatchItems(keys)

    fun getWatchDeviceAsFlow() = databaseDao.getWatchDeviceAsFlow()

    suspend fun getWatchDevice() = databaseDao.getWatchDevice()

    suspend fun getWatchDevice(nodeId: String) = databaseDao.getWatchDevice(nodeId)

    suspend fun insertWatchDevice(device: WatchDeviceEntity) = databaseDao.insertWatchDevice(device)

    suspend fun updateWatchUpdateError(
        nodeId: String,
        error: String?,
    ) = databaseDao.updateWatchUpdateError(nodeId, error)

    fun getRecognizedSongs() = databaseDao.getRecognizedSongs()

    /** Saves [song] and drops all but the [limit] recognized last. */
    suspend fun saveRecognizedSong(
        song: RecognizedSongEntity,
        limit: Int,
    ) {
        databaseDao.insertRecognizedSong(song)
        databaseDao.keepNewestRecognizedSongs(limit)
    }

    suspend fun deleteRecognizedSong(
        title: String,
        artist: String,
    ) = databaseDao.deleteRecognizedSong(title, artist)

    suspend fun deleteRecognizedSongs() = databaseDao.deleteRecognizedSongs()

    fun getAgentMemories() = databaseDao.getAgentMemories()

    suspend fun insertAgentMemory(memory: AgentMemoryEntity): Long = databaseDao.insertAgentMemory(memory)

    suspend fun deleteAgentMemory(id: Long) = databaseDao.deleteAgentMemory(id)

    suspend fun deleteAgentMemories() = databaseDao.deleteAgentMemories()

    fun getEqualizerPresets() = databaseDao.getEqualizerPresets()

    suspend fun saveEqualizerPreset(preset: EqualizerPresetEntity) = databaseDao.insertEqualizerPreset(preset)

    suspend fun deleteEqualizerPreset(name: String) = databaseDao.deleteEqualizerPreset(name)

    /** Null while [outputKey] has no curve of its own. */
    fun getEqualizerOutput(outputKey: String) = databaseDao.getEqualizerOutput(outputKey)

    suspend fun saveEqualizerOutput(output: EqualizerOutputEntity) = databaseDao.insertEqualizerOutput(output)

    suspend fun getPreparingSongs(
        limit: Int,
        offset: Int,
    ) = databaseDao.getPreparingSongs(
        limit,
        offset,
    )

    suspend fun insertNewFormat(format: NewFormatEntity) = databaseDao.insertNewFormat(format)

    suspend fun getNewFormat(videoId: String) = databaseDao.getNewFormat(videoId)

    suspend fun updateNewFormat(newFormatEntity: NewFormatEntity) = databaseDao.updateNewFormat(newFormatEntity)

    suspend fun getNewFormatAsFlow(videoId: String) = databaseDao.getNewFormatAsFlow(videoId)

    suspend fun insertSongInfo(songInfo: SongInfoEntity) = databaseDao.insertSongInfo(songInfo)

    suspend fun getSongInfo(videoId: String) = databaseDao.getSongInfo(videoId)

    suspend fun recoverQueue(queueEntity: QueueEntity) = databaseDao.recoverQueue(queueEntity)

    suspend fun getQueue() = databaseDao.getQueue()

    suspend fun deleteQueue() = databaseDao.deleteQueue()

    suspend fun getLocalPlaylistByYoutubePlaylistId(playlistId: String) = databaseDao.getLocalPlaylistByYoutubePlaylistId(playlistId)

    suspend fun insertSetVideoId(setVideoIdEntity: SetVideoIdEntity) {
        databaseDao.insertSetVideoId(setVideoIdEntity)
        syncRecorder.setVideoIdAdded(setVideoIdEntity.videoId, setVideoIdEntity.youtubePlaylistId)
    }

    suspend fun getSetVideoId(
        videoId: String,
        youtubePlaylistIds: List<String>,
    ) = databaseDao.getSetVideoId(videoId, youtubePlaylistIds)

    suspend fun deleteSetVideoId(
        videoId: String,
        youtubePlaylistId: String,
    ) = databaseDao.deleteSetVideoId(videoId, youtubePlaylistId)

    suspend fun insertPairSongLocalPlaylist(pairSongLocalPlaylist: PairSongLocalPlaylist) {
        databaseDao.insertPairSongLocalPlaylist(pairSongLocalPlaylist)
        syncRecorder.playlistTrack(pairSongLocalPlaylist.playlistId, pairSongLocalPlaylist.songId, inPlaylist = true)
    }

    suspend fun unsyncLocalPlaylist(id: Long) {
        databaseDao.unsyncLocalPlaylist(id)
        // The playlist row now carries no link, so the other device unlinks it too.
        syncRecorder.playlistMeta(id)
    }

    suspend fun getPlaylistPairOfSong(
        videoId: String,
        localPlaylistId: Long,
    ) = databaseDao.getPlaylistPairOfSong(videoId, localPlaylistId)

    suspend fun getPlaylistPairSong(
        playlistId: Long,
        limit: Int,
        offset: Int,
    ) = databaseDao.getPlaylistPairSong(
        playlistId,
        limit,
        offset,
    )

    suspend fun getPlaylistPairSongByRowIds(
        playlistId: Long,
        rowIds: List<Int>,
    ) = databaseDao.getPlaylistPairSongByRowIds(playlistId, rowIds)

    /**
     * Search one local playlist by title or artist.
     *
     * Escaping happens here rather than in the DAO because the term is a bind parameter, not a
     * column: Room passes the value through untouched, and LIKE still reads `%` and `_` inside it
     * as wildcards. A user typing `%` would otherwise get the whole playlist back.
     */
    suspend fun searchPlaylistPairSong(
        playlistId: Long,
        query: String,
        limit: Int,
    ) = databaseDao.searchPlaylistPairSong(
        playlistId = playlistId,
        query = "%" + query.escapeForLike() + "%",
        limit = limit,
    )

    /** Every row of the playlist in [filterState]'s order. Newer first is the playlist's own order turned round. */
    suspend fun getPlaylistRows(
        playlistId: Long,
        filterState: FilterState,
    ): List<PairSongLocalPlaylist> =
        when (filterState) {
            FilterState.CustomOrder, FilterState.OlderFirst -> databaseDao.getAllPlaylistPairSongByPosition(playlistId)
            FilterState.NewerFirst -> databaseDao.getAllPlaylistPairSongByPosition(playlistId).asReversed()
            FilterState.Title -> databaseDao.getAllPlaylistPairSongByTitle(playlistId)
        }

    suspend fun setPlaylistOrder(
        playlistId: Long,
        rowIds: List<Int>,
    ): Boolean = databaseDao.setPlaylistOrder(playlistId, rowIds).also { if (it) syncRecorder.playlistOrder(playlistId) }

    suspend fun moveSongInPlaylist(
        playlistId: Long,
        fromIndex: Int,
        toIndex: Int,
    ): Boolean {
        val moved = databaseDao.moveSongInPlaylist(playlistId, fromIndex, toIndex)
        if (moved) syncRecorder.playlistOrder(playlistId)
        return moved
    }

    suspend fun editPositionOfSongInPlaylist(
        playlistId: Long,
        videoId: String,
        newPosition: Int,
    ) {
        databaseDao.editPositionOfSongInPlaylist(
            playlistId,
            videoId,
            newPosition,
        )
        syncRecorder.playlistOrder(playlistId)
    }

    suspend fun getAllPlaylistPairSongByPosition(playlistId: Long) =
        databaseDao.getAllPlaylistPairSongByPosition(playlistId)

    suspend fun shiftPositionsForward(
        playlistId: Long,
        from: Int,
        to: Int,
    ) = databaseDao.shiftPositionsForward(playlistId, from, to)

    suspend fun shiftPositionsBackward(
        playlistId: Long,
        from: Int,
        to: Int,
    ) = databaseDao.shiftPositionsBackward(playlistId, from, to)

    suspend fun deletePairSongLocalPlaylist(
        playlistId: Long,
        videoId: String,
    ) {
        databaseDao.deletePairSongLocalPlaylist(playlistId, videoId)
        syncRecorder.playlistTrack(playlistId, videoId, inPlaylist = false)
    }

    /**
     * Removes exactly the row [pairId]. Library sync tracks a song as in the playlist or not, so it
     * hears the song left only once its last copy is gone; dropping one of several copies only
     * moves the order.
     *
     * @return false when the row no longer exists.
     */
    suspend fun removePairSongFromLocalPlaylist(
        playlistId: Long,
        videoId: String,
        pairId: Int,
    ): Boolean {
        val lastCopy = databaseDao.removePairSongFromLocalPlaylist(playlistId, videoId, pairId) ?: return false
        if (lastCopy) {
            syncRecorder.playlistTrack(playlistId, videoId, inPlaylist = false)
        } else {
            syncRecorder.playlistOrder(playlistId)
        }
        return true
    }

    suspend fun getGoogleAccounts() = databaseDao.getAllGoogleAccount()

    suspend fun insertGoogleAccount(googleAccountEntity: GoogleAccountEntity) = databaseDao.insertGoogleAccount(googleAccountEntity)

    suspend fun getUsedGoogleAccount() = databaseDao.getUsedGoogleAccount()

    suspend fun deleteGoogleAccount(email: String) = databaseDao.deleteGoogleAccount(email)

    suspend fun updateGoogleAccountUsed(
        email: String,
        isUsed: Boolean,
    ) = databaseDao.updateGoogleAccountUsed(isUsed, email)

    suspend fun setInLibrary(
        videoId: String,
        inLibrary: LocalDateTime,
    ) = databaseDao.setInLibrary(videoId, inLibrary)

    suspend fun insertFollowedArtistSingleAndAlbum(followedArtistSingleAndAlbum: FollowedArtistSingleAndAlbum) =
        databaseDao.insertFollowedArtistSingleAndAlbum(followedArtistSingleAndAlbum)

    suspend fun deleteFollowedArtistSingleAndAlbum(channelId: String) = databaseDao.deleteFollowedArtistSingleAndAlbum(channelId)

    suspend fun getFollowedArtistSingleAndAlbum(channelId: String) = databaseDao.getFollowedArtistSingleAndAlbum(channelId)

    suspend fun getAllFollowedArtistSingleAndAlbums(
        limit: Int,
        offset: Int,
    ) = databaseDao.getAllFollowedArtistSingleAndAlbum(
        limit,
        offset,
    )

    suspend fun insertNotification(notificationEntity: NotificationEntity) = databaseDao.insertNotification(notificationEntity)

    suspend fun getAllNotification() = databaseDao.getAllNotification()

    suspend fun countNotificationByLink(link: String) = databaseDao.countNotificationByLink(link)

    suspend fun deleteNotification(id: Long) = databaseDao.deleteNotification(id)

    suspend fun deleteNotificationsByChannelId(channelId: String) = databaseDao.deleteNotificationsByChannelId(channelId)

    suspend fun getTranslatedLyrics(
        videoId: String,
        language: String,
    ) = databaseDao.getTranslatedLyrics(videoId, language)

    suspend fun removeTranslatedLyrics(
        videoId: String,
        language: String,
    ) = databaseDao.removeTranslatedLyrics(videoId, language)

    suspend fun insertTranslatedLyrics(translatedLyricsEntity: TranslatedLyricsEntity) = databaseDao.insertTranslatedLyrics(translatedLyricsEntity)

    suspend fun insertPodcast(podcastsEntity: PodcastsEntity) = databaseDao.insertPodcast(podcastsEntity)

    suspend fun insertEpisodes(episodes: List<EpisodeEntity>) = databaseDao.insertEpisodes(episodes)

    suspend fun getPodcastWithEpisodes(podcastId: String) = databaseDao.getPodcastWithEpisodes(podcastId)

    suspend fun getAllPodcasts(limit: Int) = databaseDao.getAllPodcasts(limit)

    suspend fun getAllPodcastWithEpisodes(
        limit: Int,
        offset: Int,
    ) = databaseDao.getAllPodcastWithEpisodes(
        limit,
        offset,
    )

    suspend fun getPodcast(podcastId: String) = databaseDao.getPodcast(podcastId)

    suspend fun getFavoritePodcasts(
        limit: Int,
        offset: Int,
    ) = databaseDao.getFavoritePodcasts(
        limit,
        offset,
    )

    suspend fun getEpisode(videoId: String) = databaseDao.getEpisode(videoId)

    suspend fun deletePodcast(podcastId: String) = databaseDao.deletePodcast(podcastId)

    suspend fun favoritePodcast(
        podcastId: String,
        isFavorite: Boolean,
    ): Boolean {
        val podcast = databaseDao.getPodcast(podcastId)
        if (podcast != null) {
            val updatedPodcast =
                podcast.copy(
                    isFavorite = isFavorite,
                    favoriteTime = if (isFavorite) now() else null,
                )
            val saved = databaseDao.insertPodcast(updatedPodcast) > 0
            if (saved) syncRecorder.flag(SyncKind.PODCAST_FAVORITE, podcastId, isFavorite)
            return saved
        } else {
            return false
        }
    }

    suspend fun getPodcastEpisodes(
        podcastId: String,
        limit: Int,
        offset: Int,
    ) = databaseDao.getPodcastEpisodes(
        podcastId,
        limit,
        offset,
    )

    suspend fun updatePodcastInLibraryNow(id: String) = databaseDao.updatePodcastInLibrary(id,
        now()
    )

    suspend fun insertYourYouTubePlaylist(yourYouTubePlaylist: YourYouTubePlaylistList) =
        databaseDao.insertYourYouTubePlaylist(yourYouTubePlaylist)

    suspend fun getYourYouTubePlaylistList(
        emailPageId: String
    ): YourYouTubePlaylistList? =
        databaseDao.getYourYouTubePlaylistList(emailPageId)

    suspend fun deleteAllYourYouTubePlaylist() =
        databaseDao.deleteAllYourYouTubePlaylist()


    // ========== AutoEq ==========

    suspend fun getAutoEqEntryCount(): Int = databaseDao.getAutoEqEntryCount()

    suspend fun searchAutoEqEntries(
        query: String,
        limit: Int,
    ): List<AutoEqEntryEntity> =
        if (query.isBlank()) {
            databaseDao.getAutoEqEntries(limit)
        } else {
            databaseDao.searchAutoEqEntries(query.escapeForLike(), limit)
        }

    suspend fun getAutoEqCurve(path: String): AutoEqCurveEntity? = databaseDao.getAutoEqCurve(path)

    suspend fun insertAutoEqCurve(curve: AutoEqCurveEntity) = databaseDao.insertAutoEqCurve(curve)

    suspend fun getAutoEqCachedCurvePaths(): List<String> = databaseDao.getAutoEqCachedCurvePaths()

    suspend fun getAutoEqIndexMeta(): AutoEqIndexMetaEntity? = databaseDao.getAutoEqIndexMeta()

    /** Records that the cache was checked, without touching the rows it describes. */
    suspend fun updateAutoEqIndexMeta(meta: AutoEqIndexMetaEntity) = databaseDao.upsertAutoEqIndexMeta(meta)

    suspend fun replaceAutoEqIndex(
        entries: List<AutoEqEntryEntity>,
        meta: AutoEqIndexMetaEntity,
    ) = databaseDao.replaceAutoEqIndex(entries, meta)
}

/**
 * Escapes the LIKE wildcards in a user-typed term, for use with `ESCAPE '\\'`.
 *
 * The backslash goes first: escaping it after `_` and `%` would escape the backslashes this very
 * function just added, turning `\_` back into a literal backslash followed by a wildcard.
 */
private fun String.escapeForLike(): String =
    replace("\\", "\\\\")
        .replace("_", "\\_")
        .replace("%", "\\%")
