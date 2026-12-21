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

package com.maxrave.data.io

import com.maxrave.common.DB_NAME
import com.maxrave.logger.Logger
import okio.FileSystem
import okio.Path
import okio.Path.Companion.toPath

private const val TAG = "IosStorage"
private var migrated = false

/**
 * Builds up to 2026-12-11 kept everything in Documents. Documents is now the "SimpMusic" folder the
 * Files app shows, so the app's own data (database, settings with the sign-in cookies, Library sync
 * files, and the SimpMusic folder with downloaded songs, logs and playlist covers) moves once to
 * [appDataDirectory], and old automatic backups move to Documents/[IOS_BACKUP_FOLDER]. Files saved from
 * the song info sheet stay in Documents/Downloads, where they already were.
 *
 * Must run before anything opens the database, a DataStore or the log files. Both folders are in the
 * app's container on one volume, so every move is a rename. A move that fails leaves that item where
 * it was and is logged; one whose target already exists is merged item by item, never overwritten.
 */
fun migrateIosStorage() {
    if (migrated) return
    migrated = true
    val fs = FileSystem.SYSTEM
    val documents = documentsDirectory().toPath()
    val appData = appDataDirectory().toPath()
    // Before the SimpMusic folder moves, so the backups stay where the user can see them.
    move(fs, documents / "SimpMusic" / "backups", documents / IOS_BACKUP_FOLDER)
    for (item in fs.listOrNull(documents).orEmpty()) {
        val name = item.name
        val private =
            name == DB_NAME ||
                name.startsWith("$DB_NAME-") ||
                name.endsWith(".preferences_pb") ||
                name == "sync-backups" ||
                name == "SimpMusic"
        if (private) move(fs, item, appData / name)
    }
}

private fun move(
    fs: FileSystem,
    source: Path,
    target: Path,
) {
    val sourceMetadata = fs.metadataOrNull(source) ?: return
    runCatching {
        val targetMetadata = fs.metadataOrNull(target)
        when {
            targetMetadata == null -> {
                target.parent?.let { fs.createDirectories(it) }
                fs.atomicMove(source, target)
                Logger.i(TAG, "Moved ${source.name}")
            }
            sourceMetadata.isDirectory && targetMetadata.isDirectory -> {
                fs.list(source).forEach { move(fs, it, target / it.name) }
                if (fs.list(source).isEmpty()) fs.delete(source)
            }
            else -> Logger.w(TAG, "Kept ${source.name}: the new location already has one")
        }
    }.onFailure { Logger.e(TAG, "Could not move ${source.name}: ${it.message}") }
}
