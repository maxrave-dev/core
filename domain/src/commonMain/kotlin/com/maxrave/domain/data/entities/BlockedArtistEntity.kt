package com.maxrave.domain.data.entities

import androidx.room.Entity
import androidx.room.PrimaryKey

/**
 * An artist the user blocked. [key] is the [channelId], or the name for a credit YouTube sent without one.
 * [blockedAt] is epoch milliseconds.
 */
@Entity(tableName = "blocked_artist")
data class BlockedArtistEntity(
    @PrimaryKey(autoGenerate = false) val key: String,
    val channelId: String?,
    val name: String,
    val thumbnail: String?,
    val blockedAt: Long,
)
