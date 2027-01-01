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
 * One thing the user pinned to Home's Speed dial, in the order of [pinnedAt]. It keeps its own title and
 * cover, so it stays whole after Clear listening history has taken the song or album it came from.
 */
@Entity(tableName = "speed_dial_pin")
data class SpeedDialPinEntity(
    /** What makes it one thing, whatever screen it was pinned from: see SpeedDialPin.key. */
    @PrimaryKey val pinKey: String,
    /** One of SpeedDialKind's names. */
    val kind: String,
    val id: String,
    val title: String,
    /** Who it is by, each with its channel in [artistIds]; an empty text there where none is known. */
    val artistNames: List<String>?,
    val artistIds: List<String>?,
    val thumbnail: String?,
    /** What an album's play button plays. */
    val playlistId: String?,
    /** Epoch milliseconds. */
    val pinnedAt: Long,
)
