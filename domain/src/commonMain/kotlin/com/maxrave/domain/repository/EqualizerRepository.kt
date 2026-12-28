/*
 * SimpMusic - https://github.com/maxrave-dev/SimpMusic
 * Copyright (C) 2023-present maxrave-dev and contributors
 *
 * Licensed under the GNU General Public License v3.0 with additional terms
 * under section 7 (see the LICENSE file). In short:
 * - Do not use this code in closed-source or non-GPL software. Any software
 *   that includes it and is distributed must be released, with its full
 *   source code, under the GPL v3.
 * - Keep this notice intact and show "Based on SimpMusic by maxrave-dev"
 *   in the app's About or Credits screen.
 * - Give modified versions a different name, application ID and icon, and do
 *   not use the SimpMusic name or logo.
 * - Do not use this code to train, fine-tune or evaluate AI models.
 *
 * Violations will be reported, including DMCA takedown notices to the
 * hosting service or app store.
 */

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

    /** The curve [target] plays: its own, or the shared one while it has none. Null is the shared one itself. */
    suspend fun curveOf(target: String?): EqualizerSettings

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
