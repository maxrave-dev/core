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
import com.maxrave.domain.data.entities.RecognizedSongEntity
import com.maxrave.domain.data.model.recognition.RecognizedSong
import com.maxrave.domain.repository.RecognitionHistoryRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext

private const val MAX_SONGS = 200

internal class RecognitionHistoryRepositoryImpl(
    private val localDataSource: LocalDataSource,
) : RecognitionHistoryRepository {
    override val history: Flow<List<RecognizedSong>> =
        localDataSource
            .getRecognizedSongs()
            .map { rows -> rows.map { RecognizedSong(it.title, it.artist, it.coverArt, it.recognizedAt) } }
            .flowOn(Dispatchers.IO)

    override suspend fun add(song: RecognizedSong) =
        withContext(Dispatchers.IO) {
            localDataSource.saveRecognizedSong(
                RecognizedSongEntity(song.title, song.artist, song.coverArt, song.recognizedAt),
                limit = MAX_SONGS,
            )
        }

    override suspend fun remove(song: RecognizedSong) = withContext(Dispatchers.IO) { localDataSource.deleteRecognizedSong(song.title, song.artist) }

    override suspend fun clear() = withContext(Dispatchers.IO) { localDataSource.deleteRecognizedSongs() }
}
