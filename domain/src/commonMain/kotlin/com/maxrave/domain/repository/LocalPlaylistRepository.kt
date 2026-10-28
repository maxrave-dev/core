package com.maxrave.domain.repository

import androidx.paging.PagingData
import com.maxrave.domain.data.entities.LocalPlaylistEntity
import com.maxrave.domain.data.entities.PairSongLocalPlaylist
import com.maxrave.domain.data.entities.SetVideoIdEntity
import com.maxrave.domain.data.entities.SongEntity
import com.maxrave.domain.data.model.browse.album.Track
import com.maxrave.domain.data.model.browse.playlist.PlaylistState
import com.maxrave.domain.utils.FilterState
import com.maxrave.domain.utils.LocalResource
import kotlinx.coroutines.flow.Flow
import kotlinx.datetime.LocalDateTime

interface LocalPlaylistRepository {
    fun getLocalPlaylist(id: Long): Flow<LocalResource<LocalPlaylistEntity?>>

    /** How many entries of the playlist are whole albums; [LocalPlaylistEntity.tracks] only holds songs. */
    suspend fun getAlbumCountOfLocalPlaylist(id: Long): Int

    fun getAllLocalPlaylists(): Flow<List<LocalPlaylistEntity>>

    suspend fun updateLocalPlaylistTracks(
        tracks: List<String>,
        id: Long,
    )

    suspend fun updateLocalPlaylistDownloadState(
        downloadState: Int,
        id: Long,
    )

    suspend fun updateLocalPlaylistYouTubePlaylistSyncState(
        id: Long,
        syncState: Int,
    )

    suspend fun insertPairSongLocalPlaylist(pairSongLocalPlaylist: PairSongLocalPlaylist)

    /** The rows [rowIds] of the playlist, in the order of [rowIds] (a shuffled order stays shuffled). */
    fun getPlaylistPairSongByRowIds(
        playlistId: Long,
        rowIds: List<Int>,
    ): Flow<List<PairSongLocalPlaylist>?>

    /** Every row of the playlist, one per copy of a song, in playlist order. */
    suspend fun getPlaylistRows(playlistId: Long): List<PairSongLocalPlaylist>

    fun getPlaylistPairSongByOffset(
        playlistId: Long,
        offset: Int,
        filterState: FilterState,
    ): Flow<List<PairSongLocalPlaylist>?>

    fun getPlaylistPairSongByTime(
        playlistId: Long,
        filterState: FilterState,
        localDateTime: LocalDateTime,
    ): Flow<List<PairSongLocalPlaylist>?>

    fun getPlaylistPairOfSong(
        playlistId: Long,
        videoId: String,
    ): Flow<PairSongLocalPlaylist?>

    fun changePositionOfSongInPlaylist(
        playlistId: Long,
        videoId: String,
        newPosition: Int,
    ): Flow<String>

    /**
     * Move a song within a synced playlist: updates both YouTube (via API) and local DB positions.
     * @param playlistId Local playlist ID
     * @param fromIndex The current index of the item being moved (0-based, in CustomOrder)
     * @param toIndex The target index to move the item to (0-based, in CustomOrder)
     * @return Flow<LocalResource<String>> success/error message
     */
    fun moveItemInSyncedPlaylist(
        playlistId: Long,
        fromIndex: Int,
        toIndex: Int,
    ): Flow<LocalResource<String>>

    /**
     * Move a song within an unsynced local playlist: updates local DB positions only.
     * Items between the two indexes are shifted by one so the moved item lands at [toIndex]
     * without displacing anything else.
     * @param playlistId Local playlist ID
     * @param fromIndex The current index of the item being moved (0-based, in CustomOrder)
     * @param toIndex The target index to move the item to (0-based, in CustomOrder)
     * @return Flow<LocalResource<String>> success/error message
     */
    fun moveItemInLocalPlaylist(
        playlistId: Long,
        fromIndex: Int,
        toIndex: Int,
    ): Flow<LocalResource<String>>

    fun downloadStateFlow(id: Long): Flow<Int>

    fun getAllDownloadingLocalPlaylists(): Flow<List<LocalPlaylistEntity>>

    fun listTrackFlow(id: Long): Flow<List<String>>

    /**
     * Search one local playlist by song title or artist name.
     *
     * A plain list, not [PagingData]: a search box already bounds its own result, and paging is
     * for a list whose end is unknown. Keeping it separate also leaves the paged reader — which
     * carries in-place reordering and removal — untouched.
     */
    fun searchTracks(
        id: Long,
        query: String,
        limit: Int = 200,
    ): Flow<List<Pair<SongEntity, PairSongLocalPlaylist>>>

    fun getTracksPaging(
        id: Long,
        filter: FilterState,
    ): Flow<PagingData<Pair<SongEntity, PairSongLocalPlaylist>>>

    /** Every song of the playlist in [filterState]'s order, the order the playlist screen lists and plays it in. */
    suspend fun getFullPlaylistTracks(
        id: Long,
        filterState: FilterState = FilterState.CustomOrder,
    ): List<SongEntity>

    /**
     * Every entry of the playlist in CustomOrder, songs and album entries alike. Playback reads the
     * whole list through this rather than through the paged reader: an album entry expands to
     * several tracks, so a page boundary can fall in the middle of an album and the queue would
     * have to be stitched together again on every continuation.
     */
    suspend fun getAllPlaylistPairSongByPosition(id: Long): List<PairSongLocalPlaylist>

    fun insertLocalPlaylist(
        localPlaylist: LocalPlaylistEntity,
        successMessage: String,
    ): Flow<LocalResource<String>>

    fun deleteLocalPlaylist(
        id: Long,
        successMessage: String,
    ): Flow<LocalResource<String>>

    fun updateTitleLocalPlaylist(
        id: Long,
        newTitle: String,
        updatedMessage: String,
        updatedYtMessage: String,
        errorMessage: String,
    ): Flow<LocalResource<String>>

    fun updateThumbnailLocalPlaylist(
        id: Long,
        newThumbnail: String,
        successMessage: String,
    ): Flow<LocalResource<String>>

    fun updateDownloadState(
        id: Long,
        downloadState: Int,
        successMessage: String,
    ): Flow<LocalResource<String>>

    fun syncYouTubePlaylistToLocalPlaylist(
        playlist: PlaylistState,
        tracks: List<Track>,
        successMessage: String,
        errorMessage: String,
    ): Flow<LocalResource<String>>

    fun syncLocalPlaylistToYouTubePlaylist(
        playlistId: Long,
        successMessage: String,
        errorMessage: String,
    ): Flow<LocalResource<String>>

    fun unsyncLocalPlaylist(
        id: Long,
        successMessage: String,
    ): Flow<LocalResource<String>>

    fun updateSyncState(
        id: Long,
        syncState: Int,
        successMessage: String,
    ): Flow<LocalResource<String>>

    fun updateYouTubePlaylistId(
        id: Long,
        youtubePlaylistId: String,
        successMessage: String,
    ): Flow<LocalResource<String>>

    fun updateListTrackSynced(id: Long): Flow<Boolean>

    fun addTrackToLocalPlaylist(
        id: Long,
        song: SongEntity,
        successMessage: String,
        updatedYtMessage: String,
        errorMessage: String,
    ): Flow<LocalResource<String>>

    /**
     * Add a whole album to a local playlist as ONE entry, kept in sync with no YouTube playlist
     * (the album is not expanded to its tracks). Its artwork, title and artist ride along so the
     * row can be drawn without a network call; the tracks are resolved from [albumBrowseId] when
     * it is played.
     */
    fun addAlbumToLocalPlaylist(
        id: Long,
        albumBrowseId: String,
        title: String?,
        thumbnail: String?,
        artistName: String?,
        successMessage: String,
    ): Flow<LocalResource<String>>

    /** Removes the playlist row [pairId] of [song], exactly the copy the user picked. */
    fun removeTrackFromLocalPlaylist(
        id: Long,
        song: SongEntity,
        pairId: Int,
        successMessage: String,
        updatedYtMessage: String,
        errorMessage: String,
    ): Flow<LocalResource<String>>

    /**
     * Remove the entry whose own id is [pairId]. Unlike [removeTrackFromLocalPlaylist] this needs no
     * song, so it is the path an album entry takes — an album exists only in this playlist, there is
     * nothing on YouTube to delete, and a song's `songId` is NULL here and would never match.
     */
    fun removeAlbumFromLocalPlaylist(
        id: Long,
        pairId: Int,
        successMessage: String,
    ): Flow<LocalResource<String>>

    fun getSuggestionsTrackForPlaylist(id: Long): Flow<LocalResource<Pair<String?, List<Track>>>>

    fun reloadSuggestionPlaylist(reloadParams: String): Flow<LocalResource<Pair<String?, List<Track>>>>

    fun getYouTubeSetVideoId(youtubePlaylistId: String): Flow<List<SetVideoIdEntity>>

    fun addYouTubePlaylistItem(
        youtubePlaylistId: String,
        videoId: String,
    ): Flow<LocalResource<String>>
}