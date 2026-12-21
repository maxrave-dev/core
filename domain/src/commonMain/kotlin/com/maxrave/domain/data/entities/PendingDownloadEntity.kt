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
 * A download that waits for the user: paused by Pause all ([PAUSED]) or failed ([FAILED]), until Resume
 * or Retry, a removal or a finished download takes it off. Kept in the database so the Downloaded
 * card still knows them after a restart on iOS and Desktop, whose downloaders keep nothing on disk.
 * [updatedAt] is epoch milliseconds.
 */
@Entity(tableName = "pending_download")
data class PendingDownloadEntity(
    @PrimaryKey(autoGenerate = false) val videoId: String,
    val reason: Int,
    val title: String,
    val thumbnail: String?,
    val updatedAt: Long,
) {
    companion object {
        const val PAUSED = 1
        const val FAILED = 2

        /**
         * Handed to Resume or Retry on Desktop or iOS and waiting its turn; the row leaves when the song
         * starts. Rows still QUEUED when the app quits are paused again at the next start (Android's
         * queue lives in Media3 and never uses this).
         */
        const val QUEUED = 3
    }
}
