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
