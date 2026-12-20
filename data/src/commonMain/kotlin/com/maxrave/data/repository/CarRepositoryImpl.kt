package com.maxrave.data.repository

import com.maxrave.data.db.datasource.LocalDataSource
import com.maxrave.domain.data.entities.CarPinnedPlaylistEntity
import com.maxrave.domain.repository.CarRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.withContext

internal class CarRepositoryImpl(
    private val localDataSource: LocalDataSource,
) : CarRepository {
    override val pinnedPlaylists: Flow<List<CarPinnedPlaylistEntity>> =
        localDataSource.getCarPinnedPlaylists().flowOn(Dispatchers.IO)

    override suspend fun setPinnedPlaylists(playlists: List<CarPinnedPlaylistEntity>) =
        withContext(Dispatchers.IO) {
            localDataSource.replaceCarPinnedPlaylists(
                playlists
                    .distinctBy { it.pinKey }
                    .take(CarRepository.MAX_PINNED)
                    .mapIndexed { index, pin -> pin.copy(position = index) },
            )
        }
}
