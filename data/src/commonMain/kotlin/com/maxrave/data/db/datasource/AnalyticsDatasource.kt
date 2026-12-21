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