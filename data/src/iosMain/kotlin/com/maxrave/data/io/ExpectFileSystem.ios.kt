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

@file:OptIn(ExperimentalForeignApi::class)

package com.maxrave.data.io

import kotlinx.cinterop.ExperimentalForeignApi
import okio.FileSystem
import platform.Foundation.NSApplicationSupportDirectory
import platform.Foundation.NSDocumentDirectory
import platform.Foundation.NSFileManager
import platform.Foundation.NSSearchPathDirectory
import platform.Foundation.NSUserDomainMask

actual fun fileSystem(): FileSystem = FileSystem.SYSTEM
actual fun fileDir(): String = appDataDirectory() + "/SimpMusic"

/**
 * The app's own data (database, settings with the sign-in cookies, downloaded songs, logs):
 * Library/Application Support, which the Files app never shows. It is still part of the iPhone's
 * iCloud and Finder backups.
 */
fun appDataDirectory(): String = appData

/**
 * Documents, which the Files app shows as the "SimpMusic" folder (Info.plist sets UIFileSharingEnabled
 * and LSSupportsOpeningDocumentsInPlace, as LocalSend does). Only files meant for the user go here:
 * automatic backups in [IOS_BACKUP_FOLDER] and the files saved from the song info sheet.
 */
fun documentsDirectory(): String = documents

/** The automatic backups' folder inside [documentsDirectory], shown as SimpMusic › backup. */
const val IOS_BACKUP_FOLDER = "backup"

private val appData by lazy { directory(NSApplicationSupportDirectory, create = true) }
private val documents by lazy { directory(NSDocumentDirectory, create = false) }

private fun directory(
    which: NSSearchPathDirectory,
    create: Boolean,
): String =
    requireNotNull(
        NSFileManager.defaultManager
            .URLForDirectory(
                directory = which,
                inDomain = NSUserDomainMask,
                appropriateForURL = null,
                create = create,
                error = null,
            )?.path,
    )
