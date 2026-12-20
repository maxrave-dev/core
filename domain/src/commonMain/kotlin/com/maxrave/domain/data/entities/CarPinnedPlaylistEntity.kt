package com.maxrave.domain.data.entities

import androidx.room.Entity
import androidx.room.PrimaryKey

/**
 * A playlist pinned to the top of Android Auto's Home tab, at most ten, in [position] order.
 * [pinKey] is "[source]:[id]"; [source] is one of [CarPinSource]'s names.
 */
@Entity(tableName = "car_pinned_playlist")
data class CarPinnedPlaylistEntity(
    @PrimaryKey val pinKey: String,
    val source: String,
    val id: String,
    val title: String,
    val thumbnail: String?,
    val position: Int,
)

enum class CarPinSource {
    LOCAL,
    YOUTUBE,
    RADIO,
    FAVORITE,
    DOWNLOADED,
    MOST_PLAYED,
}
