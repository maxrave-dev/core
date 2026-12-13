package com.maxrave.domain.repository

import com.maxrave.domain.data.model.playback.TrackPosition
import kotlinx.coroutines.flow.Flow

/** Where podcast episodes and long tracks stopped. */
interface PlaybackPositionRepository {
    /** By video id. A track played to its end is not in it. */
    val positions: Flow<Map<String, TrackPosition>>

    /**
     * Keeps [positionMs] for a podcast, or for a track of at least [LONG_TRACK_MS]. Within the last
     * minute the track counts as finished and its position is dropped, so it starts over next time.
     */
    suspend fun save(
        videoId: String,
        positionMs: Long,
        durationMs: Long,
        isPodcast: Boolean,
    )

    /**
     * Stops saving, or starts it again. A save in progress is done once this returns, so the database file
     * can be replaced: a long track playing meanwhile keeps asking for a save every few seconds.
     */
    suspend fun setSavingPaused(paused: Boolean)

    companion object {
        const val LONG_TRACK_MS = 10 * 60 * 1000L
    }
}
