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
