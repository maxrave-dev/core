package com.maxrave.data.dataStore

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.emptyPreferences
import com.maxrave.common.SETTINGS_FILENAME
import createDataStore
import okio.Path.Companion.toPath
import org.koin.mp.KoinPlatform.getKoin

actual fun createDataStoreInstance(): DataStore<Preferences> {
    return createDataStore(
        producePath = { getKoin().get<Context>().filesDir.resolve("datastore/$SETTINGS_FILENAME.preferences_pb").absolutePath }
    )
}

actual fun createLocalDataStore(name: String): DataStore<Preferences> =
    PreferenceDataStoreFactory.createWithPath(
        // A file that cannot be read starts over empty instead of failing every write to it.
        corruptionHandler = ReplaceFileCorruptionHandler { emptyPreferences() },
        produceFile = { getKoin().get<Context>().filesDir.resolve("datastore/$name.preferences_pb").absolutePath.toPath() },
    )
