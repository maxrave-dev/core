package com.maxrave.data.librarysync

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import com.maxrave.data.db.MusicDatabase
import com.maxrave.data.io.fileSystem
import com.maxrave.logger.Logger
import com.maxrave.data.dataStore.createClosableDataStore
import kotlinx.coroutines.CancellationException
import okio.Path.Companion.toPath
import kotlinx.cinterop.ExperimentalForeignApi
import platform.Foundation.NSDocumentDirectory
import platform.Foundation.NSFileManager
import platform.Foundation.NSURL
import platform.Foundation.NSUserDomainMask

// The iPhone pairs with the Desktop as an Android phone does. The pairing file is beside the settings
// file and, like it, never part of a backup.
@OptIn(ExperimentalForeignApi::class)
internal fun documents(): String {
    val directory: NSURL? =
        NSFileManager.defaultManager.URLForDirectory(
            directory = NSDocumentDirectory,
            inDomain = NSUserDomainMask,
            appropriateForURL = null,
            create = false,
            error = null,
        )
    return requireNotNull(directory).path!!
}

actual fun createLibrarySyncDataStore(): DataStore<Preferences> = createClosableDataStore(documents() + "/library_sync.preferences_pb")

actual fun syncBackupDirectory(): String = documents() + "/sync-backups"

private const val BACKUP_TAG = "LibrarySync"
private const val BACKUPS_KEPT = 3
private const val BACKUP_EVERY_MS = 60L * 60 * 1000

/**
 * A copy of the whole database before the first merge of a pairing or a merge that removes something.
 * At most one an hour, three kept; a failed copy is logged and the merge goes on (Android's rule).
 */
internal suspend fun backupBeforeMerge(
    database: MusicDatabase,
    prefs: SyncPrefs,
) {
    val now = nowMillis()
    if (now - prefs.current().lastBackupAt < BACKUP_EVERY_MS) return
    try {
        val directory = syncBackupDirectory().toPath()
        fileSystem().createDirectories(directory)
        database.backupTo((directory / "library-$now.db").toString())
        fileSystem()
            .list(directory)
            .filter { it.name.startsWith("library-") && it.name.endsWith(".db") }
            .sortedByDescending { it.name }
            .drop(BACKUPS_KEPT)
            .forEach { fileSystem().delete(it, mustExist = false) }
        prefs.update { it.copy(lastBackupAt = now) }
    } catch (e: Exception) {
        if (e is CancellationException) throw e
        Logger.e(BACKUP_TAG, "backup before merge failed", e)
    }
}
