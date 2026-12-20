package com.maxrave.domain.repository

import com.maxrave.domain.data.entities.CarPinnedPlaylistEntity
import kotlinx.coroutines.flow.Flow

/** The playlists pinned for Android Auto. */
interface CarRepository {
    val pinnedPlaylists: Flow<List<CarPinnedPlaylistEntity>>

    /** Replaces the whole list in this order, keeping at most [MAX_PINNED]. */
    suspend fun setPinnedPlaylists(playlists: List<CarPinnedPlaylistEntity>)

    companion object {
        const val MAX_PINNED = 10
    }
}
