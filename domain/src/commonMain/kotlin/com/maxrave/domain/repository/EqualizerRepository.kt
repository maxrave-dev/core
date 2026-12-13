package com.maxrave.domain.repository

import com.maxrave.domain.data.entities.EqualizerPresetEntity
import com.maxrave.domain.data.player.EqualizerSettings
import kotlinx.coroutines.flow.Flow

/** The equalizer's curve, one for every output or one per output, and the presets the user saved. */
interface EqualizerRepository {
    /** The curve for the output in use. It does not look at the equalizer's own switch. */
    val settings: Flow<EqualizerSettings>

    /** Newest first. */
    val presets: Flow<List<EqualizerPresetEntity>>

    /**
     * Changes the curve stored for [target], the [EqualizerSettings.target] the user was looking at when
     * the edit began: the output may have changed meanwhile, and the edit must not follow it.
     */
    suspend fun update(
        target: String?,
        change: (EqualizerSettings) -> EqualizerSettings,
    )

    /** A preset already saved under [name] is overwritten. */
    suspend fun savePreset(
        name: String,
        bandsDb: List<Float>,
        preampDb: Float,
    )

    suspend fun deletePreset(name: String)
}
