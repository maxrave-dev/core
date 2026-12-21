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

import com.maxrave.domain.data.model.loginsync.DesktopInfo
import com.maxrave.domain.data.model.loginsync.LoginSyncService

/** The Android end of login sync: reads a QR, sends the chosen sign-ins. Bound on Android only. */
interface LoginSyncSenderRepository {
    suspend fun signedInServices(): List<LoginSyncService>

    /** Whether [qrText] is a login sync code at all; any other QR is ignored. */
    fun isInvite(qrText: String): Boolean

    /** Reaches the computer behind [qrText]. Throws [com.maxrave.domain.data.model.loginsync.LoginSyncException]. */
    suspend fun connect(qrText: String): DesktopInfo

    /** Sends [services] to the connected computer; returns what it took. Throws LoginSyncException. */
    suspend fun send(services: Set<LoginSyncService>): List<LoginSyncService>

    /**
     * Ends the session and, if the computer is still waiting on this phone, puts it back on its QR.
     * Returns at once — the notice is sent in the background, since callers are teardown paths.
     */
    fun disconnect()
}
