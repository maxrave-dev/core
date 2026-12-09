package com.maxrave.data.dataStore

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import com.maxrave.common.SETTINGS_FILENAME
import com.maxrave.data.librarysync.documents
import kotlinx.cinterop.ExperimentalForeignApi
import platform.Foundation.NSDocumentDirectory
import platform.Foundation.NSFileManager
import platform.Foundation.NSURL
import platform.Foundation.NSUserDomainMask

@OptIn(ExperimentalForeignApi::class)
actual fun createDataStoreInstance(): DataStore<Preferences> {
    val documentDirectory: NSURL? =
        NSFileManager.defaultManager.URLForDirectory(
            directory = NSDocumentDirectory,
            inDomain = NSUserDomainMask,
            appropriateForURL = null,
            create = false,
            error = null,
        )
    return createClosableDataStore(requireNotNull(documentDirectory).path + "/$SETTINGS_FILENAME.preferences_pb")
}

// Closable like the settings file: an in-process restart creates these stores again, and DataStore
// refuses a second instance on a file while the first one's scope is still alive.
actual fun createLocalDataStore(name: String): DataStore<Preferences> = createClosableDataStore(documents() + "/$name.preferences_pb")
