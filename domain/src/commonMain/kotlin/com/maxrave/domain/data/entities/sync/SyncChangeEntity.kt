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

package com.maxrave.domain.data.entities.sync

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * One change to a synced library item, recorded by library sync (#2663).
 *
 * On a phone it is the outbox: [serverSeq] is null until the paired computer has taken it. On the
 * computer it is the log every phone pulls from, ordered by [serverSeq]; only the newest change per
 * ([entity], [entityKey]) is kept there, except for listening history, whose keys never repeat.
 *
 * It exists because unliking or unfollowing writes the item's timestamp back to null, so without a
 * record of its own the moment of an "off" would be lost and two devices could not tell which change
 * came last.
 */
@Entity(
    tableName = "sync_change",
    indices = [
        Index(value = ["serverSeq"]),
        Index(value = ["entity", "entityKey"]),
    ],
)
data class SyncChangeEntity(
    @PrimaryKey val changeId: String,
    val entity: String,
    val entityKey: String,
    val op: String,
    val value: String? = null,
    /** Epoch milliseconds of the change on the device that made it. */
    val changedAt: Long,
    val deviceId: String,
    val serverSeq: Long? = null,
)
