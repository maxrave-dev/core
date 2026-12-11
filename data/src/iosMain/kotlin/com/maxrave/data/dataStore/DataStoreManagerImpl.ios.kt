package com.maxrave.data.dataStore

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import com.maxrave.common.SETTINGS_FILENAME
import com.maxrave.data.io.appDataDirectory

// The settings file carries the sign-in cookies, so it lives in the app's hidden folder, never in the
// Documents folder the Files app shows.
actual fun createDataStoreInstance(): DataStore<Preferences> =
    createClosableDataStore(appDataDirectory() + "/$SETTINGS_FILENAME.preferences_pb")

// Closable like the settings file: an in-process restart creates these stores again, and DataStore
// refuses a second instance on a file while the first one's scope is still alive.
actual fun createLocalDataStore(name: String): DataStore<Preferences> = createClosableDataStore(appDataDirectory() + "/$name.preferences_pb")
