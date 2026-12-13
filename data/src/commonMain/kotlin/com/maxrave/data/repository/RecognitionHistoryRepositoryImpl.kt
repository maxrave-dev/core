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
