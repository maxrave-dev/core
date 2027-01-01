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
import com.maxrave.domain.data.entities.SpeedDialPinEntity
import com.maxrave.domain.data.model.home.SpeedDialKind
import com.maxrave.domain.data.model.home.SpeedDialPin
import com.maxrave.domain.data.model.searchResult.songs.Artist
import com.maxrave.domain.repository.SpeedDialRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import kotlin.time.Clock
import kotlin.time.ExperimentalTime

internal class SpeedDialRepositoryImpl(
    private val localDataSource: LocalDataSource,
) : SpeedDialRepository {
    // The query reads local_playlist too, so every change to any playlist of this app runs it again.
    override val pins: Flow<List<SpeedDialPin>> =
        localDataSource
            .getSpeedDialPins()
            .map { rows -> rows.mapNotNull { it.toPin() } }
            .distinctUntilChanged()
            .flowOn(Dispatchers.IO)

    override suspend fun setPinned(
        pin: SpeedDialPin,
        pinned: Boolean,
    ) = withContext(Dispatchers.IO) {
        if (pinned) localDataSource.insertSpeedDialPin(pin.toRow()) else localDataSource.deleteSpeedDialPin(pin.key)
    }
}

/** Null for a kind a newer version of the app has added, which a restored backup can hold. */
private fun SpeedDialPinEntity.toPin(): SpeedDialPin? {
    val kind = SpeedDialKind.entries.firstOrNull { it.name == kind } ?: return null
    return SpeedDialPin(
        kind = kind,
        id = id,
        title = title,
        artists =
            artistNames.orEmpty().mapIndexed { at, name ->
                Artist(artistIds?.getOrNull(at)?.takeIf { it.isNotEmpty() }, name)
            },
        thumbnail = thumbnail,
        playlistId = playlistId,
    )
}

@OptIn(ExperimentalTime::class)
private fun SpeedDialPin.toRow() =
    SpeedDialPinEntity(
        pinKey = key,
        kind = kind.name,
        id = id,
        title = title,
        artistNames = artists.map { it.name },
        artistIds = artists.map { it.id.orEmpty() },
        thumbnail = thumbnail,
        playlistId = playlistId,
        pinnedAt = Clock.System.now().toEpochMilliseconds(),
    )
