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
