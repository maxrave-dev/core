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
import androidx.datastore.core.FileStorage
import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.PreferencesFileSerializer
import androidx.datastore.preferences.core.emptyPreferences
import com.maxrave.data.dataStore.ReadsWaitForWritesStorage
import com.maxrave.data.db.MusicDatabase
import com.maxrave.data.io.getHomeFolderPath
import com.maxrave.logger.Logger
import kotlinx.coroutines.CancellationException
import java.io.File

// Same storage as the settings file, for the same Windows reason (see ReadsWaitForWritesStorage).
actual fun createLibrarySyncDataStore(): DataStore<Preferences> =
    PreferenceDataStoreFactory.create(
        storage =
            ReadsWaitForWritesStorage(
                FileStorage(PreferencesFileSerializer) {
                    File(getHomeFolderPath(listOf(".simpmusic")), "library_sync.preferences_pb").absoluteFile
                },
            ),
        // A file that cannot be read starts over unpaired instead of failing every synced write.
        corruptionHandler = ReplaceFileCorruptionHandler { emptyPreferences() },
    )

actual fun syncBackupDirectory(): String = getHomeFolderPath(listOf(".simpmusic", "sync-backups"))

private const val BACKUP_TAG = "LibrarySync"
private const val BACKUPS_KEPT = 3
private const val BACKUP_EVERY_MS = 60L * 60 * 1000

/**
 * A copy of the whole database before the first merge of a pairing or a merge that removes something.
 * At most one an hour (an hour-old copy is as good a way back), three kept. A failed copy is logged
 * and the merge goes on: every change it carries is one the user made on the other device.
 */
internal suspend fun backupBeforeMerge(
    database: MusicDatabase,
    prefs: SyncPrefs,
) {
    val now = nowMillis()
    if (now - prefs.current().lastBackupAt < BACKUP_EVERY_MS) return
    try {
        val directory = File(syncBackupDirectory()).apply { mkdirs() }
        database.backupTo(File(directory, "library-$now.db").absolutePath)
        directory
            .listFiles { file -> file.name.startsWith("library-") && file.name.endsWith(".db") }
            ?.sortedByDescending { it.name }
            ?.drop(BACKUPS_KEPT)
            ?.forEach { it.delete() }
        prefs.update { it.copy(lastBackupAt = now) }
    } catch (e: Exception) {
        if (e is CancellationException) throw e
        Logger.e(BACKUP_TAG, "backup before merge failed", e)
    }
}
