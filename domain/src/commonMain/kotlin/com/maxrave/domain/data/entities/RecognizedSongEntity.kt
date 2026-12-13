package com.maxrave.domain.data.entities

import androidx.room.Entity

/** One song the microphone recognized; recognized again, its row moves up. [recognizedAt] is epoch milliseconds. */
@Entity(tableName = "recognized_song", primaryKeys = ["title", "artist"])
data class RecognizedSongEntity(
    val title: String,
    val artist: String,
    val coverArt: String?,
    val recognizedAt: Long,
)
