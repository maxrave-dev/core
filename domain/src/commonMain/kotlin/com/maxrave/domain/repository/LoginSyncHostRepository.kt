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

package com.maxrave.domain.repository

import com.maxrave.domain.data.model.loginsync.LoginSyncHostState
import com.maxrave.domain.data.model.loginsync.NetAddress
import kotlinx.coroutines.flow.StateFlow

/** The Desktop end of login sync: shows a QR, receives the phone's sign-ins. Bound on Desktop only. */
interface LoginSyncHostRepository {
    val state: StateFlow<LoginSyncHostState>

    /** Opens a fresh session — new key, new port — replacing any previous one. */
    suspend fun start()

    /** Re-points the QR at [address]; the session keeps running. */
    fun select(address: NetAddress)

    suspend fun expire()

    /**
     * Stops the session in the background and returns at once. Not suspend on purpose: callers are
     * teardown paths (a dismissed dialog, a cleared ViewModel) whose own scope is already going away.
     */
    fun stop()
}
