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
