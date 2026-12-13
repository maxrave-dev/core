package com.maxrave.domain.data.entities

import androidx.room.Entity
import androidx.room.PrimaryKey

/**
 * The equalizer curve of one output, under the key the player gives the device (`AudioOutput.key`).
 * [bandsDb] is comma separated, blank when flat; [autoEqProfile] is the label and gains of an AutoEq import.
 */
@Entity(tableName = "equalizer_output")
data class EqualizerOutputEntity(
    @PrimaryKey(autoGenerate = false) val outputKey: String,
    val bandsDb: String,
    val preampDb: Float,
    val autoEqProfile: String,
)
