package com.maxrave.domain.data.entities

import androidx.room.Entity
import androidx.room.PrimaryKey

/** An equalizer curve the user saved. [bandsDb] is comma separated, blank when flat; [savedAt] is epoch milliseconds. */
@Entity(tableName = "equalizer_preset")
data class EqualizerPresetEntity(
    @PrimaryKey(autoGenerate = false) val name: String,
    val bandsDb: String,
    val preampDb: Float,
    val savedAt: Long,
)
