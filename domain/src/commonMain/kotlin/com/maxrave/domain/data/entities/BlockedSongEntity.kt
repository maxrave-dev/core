package com.maxrave.domain.data.entities

import androidx.room.Entity
import androidx.room.PrimaryKey

/** A song the user blocked, with what its row in the Blocked list shows. [blockedAt] is epoch milliseconds. */
@Entity(tableName = "blocked_song")
data class BlockedSongEntity(
    @PrimaryKey(autoGenerate = false) val videoId: String,
    val title: String,
    val artists: String,
    val thumbnail: String?,
    val blockedAt: Long,
)
