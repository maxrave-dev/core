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

package com.maxrave.data.librarysync

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import com.maxrave.data.db.MusicDatabase
import com.maxrave.data.io.fileSystem
import com.maxrave.logger.Logger
import com.maxrave.data.dataStore.createClosableDataStore
import kotlinx.coroutines.CancellationException
import okio.Path.Companion.toPath
import com.maxrave.data.io.appDataDirectory

// The iPhone pairs with the Desktop as an Android phone does. The pairing file is beside the settings
// file and, like it, never part of a backup.
actual fun createLibrarySyncDataStore(): DataStore<Preferences> = createClosableDataStore(appDataDirectory() + "/library_sync.preferences_pb")

actual fun syncBackupDirectory(): String = appDataDirectory() + "/sync-backups"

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
