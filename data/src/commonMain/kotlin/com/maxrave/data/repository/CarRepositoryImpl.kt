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
