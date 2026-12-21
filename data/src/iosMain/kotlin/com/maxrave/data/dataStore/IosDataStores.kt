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
