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

import kotlinx.coroutines.flow.Flow

/**
 * The Discord login behind Rich Presence. A Full build logs in through Discord's OAuth page; a FOSS
 * build carries no Discord application and keeps the token its WebView login stored, used by kizzy.
 */
interface DiscordRepository {
    /** True when this build logs in through OAuth, false when it uses kizzy's token. */
    val isOAuth: Boolean

    val loggedIn: Flow<Boolean>

    /** The Discord page to open for an OAuth login, or null when this build has no OAuth. */
    fun startLogin(): String?

    /**
     * Finishes the OAuth login from the link Discord redirected to, whether it arrived through the
     * `simpmusic://discord-auth` callback or was pasted by hand. False when it cannot be completed.
     */
    suspend fun completeLogin(callbackUrl: String): Boolean

    /**
     * The token the gateway identifies with: the OAuth access token, refreshed first when
     * [forceRefresh] is set or it is about to expire, or kizzy's token. Null when logged out.
     */
    suspend fun accessToken(forceRefresh: Boolean = false): String?

    suspend fun logout()
}
