package com.maxrave.domain.repository

import com.maxrave.domain.data.model.recognition.RecognizedSong
import kotlinx.coroutines.flow.Flow

/** The songs recognized through the microphone, newest first. */
interface RecognitionHistoryRepository {
    val history: Flow<List<RecognizedSong>>

    /** A song recognized before moves to the top instead of appearing twice. */
    suspend fun add(song: RecognizedSong)

    suspend fun remove(song: RecognizedSong)

    suspend fun clear()
}
