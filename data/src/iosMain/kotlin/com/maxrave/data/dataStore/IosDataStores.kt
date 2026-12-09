package com.maxrave.data.dataStore

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.job
import okio.Path.Companion.toPath

private val openScopes = mutableListOf<CoroutineScope>()

/**
 * iOS restarts the app inside its own process (it cannot relaunch one), and DataStore refuses a second
 * instance on a file until the scope the first was created with has completed. Every DataStore iOS opens
 * therefore gets a scope [closeIosDataStores] can end.
 */
internal fun createClosableDataStore(path: String): DataStore<Preferences> {
    val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    openScopes += scope
    return PreferenceDataStoreFactory.createWithPath(scope = scope, produceFile = { path.toPath() })
}

/** Releases every preferences file, so the restarted app can open them again. */
suspend fun closeIosDataStores() {
    val scopes = openScopes.toList()
    openScopes.clear()
    scopes.forEach { it.coroutineContext.job.cancelAndJoin() }
}
