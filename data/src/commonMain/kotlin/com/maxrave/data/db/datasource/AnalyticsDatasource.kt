package com.maxrave.data.db.datasource

import DatabaseDao
import com.maxrave.data.librarysync.SyncChangeRecorder
import com.maxrave.data.librarysync.newSyncId
import com.maxrave.domain.data.entities.analytics.PlaybackEventEntity
import com.maxrave.domain.extension.beforeXDays
import com.maxrave.domain.extension.now
import kotlinx.datetime.LocalDateTime

internal class AnalyticsDatasource(
    private val databaseDao: DatabaseDao,
    private val syncRecorder: SyncChangeRecorder,
) {
    // Every play gets its library-sync identity when it is written, paired or not, so pairing later
    // only has to fill in the plays made before this existed.
    suspend fun insertPlaybackEvent(
        videoId: String,
        channelIds: List<String>,
        albumBrowseId: String?,
        durationSecond: Long,
        listenedSecond: Long,
    ): Long {
        val syncId = newSyncId()
        val eventId =
            databaseDao.insertPlaybackWithArtists(
                videoId = videoId,
                channelIds = channelIds,
                albumBrowseId = albumBrowseId,
                durationSecond = durationSecond,
                listenedSecond = listenedSecond,
                syncId = syncId,
            )
        syncRecorder.play(syncId)
        return eventId
    }

    suspend fun getPlaybackEventsByOffset(
        offset: Int,
        limit: Int,
    ): List<PlaybackEventEntity> = databaseDao.getPlaybackEventsByOffset(offset, limit)

    suspend fun getPlaybackEventsByOffsetAndTimestamp(
        offset: Int,
        limit: Int,
        cutoffTimestamp: LocalDateTime,
    ): List<PlaybackEventEntity> = databaseDao.getPlaybackEventsByOffsetAndTimestamp(offset, limit, cutoffTimestamp)

    suspend fun deleteOldPlaybackEvents(cutoffTimestamp: LocalDateTime) = databaseDao.deleteOldPlaybackEvents(cutoffTimestamp)

    // Query methods for analytics reports
    suspend fun queryTopPlayedSongsLastXDays(x: Int) =
        databaseDao.queryTopPlayedSongsInRange(
            startTimestamp = now().beforeXDays(x),
            endTimestamp = now(),
        )

    suspend fun queryTopPlayedSongsInRange(
        startTimestamp: LocalDateTime,
        endTimestamp: LocalDateTime,
    ) = databaseDao.queryTopPlayedSongsInRange(startTimestamp, endTimestamp)

    suspend fun queryTopArtistsLastXDays(x: Int) =
        databaseDao.queryTopArtistsInRange(
            startTimestamp = now().beforeXDays(x),
            endTimestamp = now(),
        )

    suspend fun queryTopArtistsInRange(
        startTimestamp: LocalDateTime,
        endTimestamp: LocalDateTime,
    ) = databaseDao.queryTopArtistsInRange(startTimestamp, endTimestamp)

    suspend fun queryTopArtistsWithTimeInRange(
        startTimestamp: LocalDateTime,
        endTimestamp: LocalDateTime,
    ) = databaseDao.queryTopArtistsWithTimeInRange(startTimestamp, endTimestamp)

    suspend fun queryTopAlbumsLastXDays(x: Int) =
        databaseDao.queryTopAlbumsInRange(
            startTimestamp = now().beforeXDays(x),
            endTimestamp = now(),
        )

    suspend fun queryTopAlbumsInRange(
        startTimestamp: LocalDateTime,
        endTimestamp: LocalDateTime,
    ) = databaseDao.queryTopAlbumsInRange(startTimestamp, endTimestamp)

    suspend fun getTotalPlaybackEventCount(): Long = databaseDao.getTotalPlaybackEventCount()

    suspend fun getTotalEventArtistCount(): Long = databaseDao.getTotalEventArtistCount()

    suspend fun getTotalListeningTimeInSeconds(): Long = databaseDao.getTotalListeningTimeInSeconds()

    suspend fun getPlaybackEventCountInRange(
        startTimestamp: LocalDateTime,
        endTimestamp: LocalDateTime,
    ) = databaseDao.getPlaybackEventCountInRange(
        startTimestamp,
        endTimestamp,
    )

    suspend fun getPlaybackSamplesInRange(
        startTimestamp: LocalDateTime,
        endTimestamp: LocalDateTime,
    ) = databaseDao.getPlaybackSamplesInRange(startTimestamp, endTimestamp)

    suspend fun getSongPlaysWithGenresInRange(
        startTimestamp: LocalDateTime,
        endTimestamp: LocalDateTime,
    ) = databaseDao.getSongPlaysWithGenresInRange(startTimestamp, endTimestamp)

    fun getArtistListening(channelId: String) = databaseDao.getArtistListening(channelId)

    fun getArtistTopSong(channelId: String) = databaseDao.getArtistTopSong(channelId)

    suspend fun getSongPlaysInRange(
        startTimestamp: LocalDateTime,
        endTimestamp: LocalDateTime,
    ) = databaseDao.getSongPlaysInRange(startTimestamp, endTimestamp)

    suspend fun getArtistFirstPlaysInRange(
        startTimestamp: LocalDateTime,
        endTimestamp: LocalDateTime,
    ) = databaseDao.getArtistFirstPlaysInRange(startTimestamp, endTimestamp)

    suspend fun getDistinctTrackCountInRange(
        startTimestamp: LocalDateTime,
        endTimestamp: LocalDateTime,
    ) = databaseDao.getDistinctTrackCountInRange(startTimestamp, endTimestamp)

    suspend fun getDistinctAlbumCountInRange(
        startTimestamp: LocalDateTime,
        endTimestamp: LocalDateTime,
    ) = databaseDao.getDistinctAlbumCountInRange(startTimestamp, endTimestamp)

    suspend fun getDistinctArtistCountInRange(
        startTimestamp: LocalDateTime,
        endTimestamp: LocalDateTime,
    ) = databaseDao.getDistinctArtistCountInRange(startTimestamp, endTimestamp)

    suspend fun getNewArtistCountInRange(
        startTimestamp: LocalDateTime,
        endTimestamp: LocalDateTime,
    ) = databaseDao.getNewArtistCountInRange(startTimestamp, endTimestamp)

    suspend fun getArtistPlayCountsInRange(
        startTimestamp: LocalDateTime,
        endTimestamp: LocalDateTime,
    ) = databaseDao.getArtistPlayCountsInRange(startTimestamp, endTimestamp)

    suspend fun getDecadeCountsInRange(
        startTimestamp: LocalDateTime,
        endTimestamp: LocalDateTime,
    ) = databaseDao.getDecadeCountsInRange(startTimestamp, endTimestamp)

    suspend fun getDatedPlayCountInRange(
        startTimestamp: LocalDateTime,
        endTimestamp: LocalDateTime,
    ) = databaseDao.getDatedPlayCountInRange(startTimestamp, endTimestamp)
}