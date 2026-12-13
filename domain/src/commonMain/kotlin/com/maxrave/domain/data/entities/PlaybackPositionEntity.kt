package com.maxrave.domain.data.entities

import androidx.room.Entity
import androidx.room.PrimaryKey

/** Where a podcast episode or long track stopped. [savedAt] is epoch milliseconds, for dropping the oldest. */
@Entity(tableName = "playback_position")
data class PlaybackPositionEntity(
    @PrimaryKey(autoGenerate = false) val videoId: String,
    val positionMs: Long,
    val durationMs: Long,
    val savedAt: Long,
)
