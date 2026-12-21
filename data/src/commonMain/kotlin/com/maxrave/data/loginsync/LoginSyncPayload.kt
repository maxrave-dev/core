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

package com.maxrave.data.loginsync

import com.maxrave.domain.data.model.loginsync.LoginSyncService
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/*
 * What travels inside the loginSync service's sealed payload. The service only moves bytes; these are
 * the sign-ins those bytes mean. Only sign-ins — never settings, API keys or proxy credentials.
 */

internal val loginSyncJson = Json { ignoreUnknownKeys = true }

@Serializable
internal data class LoginBundle(
    val youtube: YouTubeLogin? = null,
    val spotifySpDc: String? = null,
    // A phone on an older version may still send `discordToken`; ignoreUnknownKeys drops it.
    val lastfm: LastfmLogin? = null,
)

/** The services [this] carries, in the order a restore writes them. */
internal fun LoginBundle.services(): List<LoginSyncService> =
    buildList {
        if (youtube != null) add(LoginSyncService.YOUTUBE)
        if (!spotifySpDc.isNullOrEmpty()) add(LoginSyncService.SPOTIFY)
        if (!lastfm?.sessionKey.isNullOrEmpty()) add(LoginSyncService.LASTFM)
    }

@Serializable
internal data class YouTubeLogin(
    val accounts: List<GoogleAccountWire>,
    val cookie: String,
    val pageId: String?,
    val authUser: Int,
    val dataSyncId: String,
)

/** GoogleAccountEntity on the wire — the Room entity itself is not serializable. */
@Serializable
internal data class GoogleAccountWire(
    val email: String,
    val name: String,
    val thumbnailUrl: String,
    val pageId: String?,
    val authUser: Int,
    val cache: String?,
    val isUsed: Boolean,
    val netscapeCookie: String?,
)

@Serializable
internal data class LastfmLogin(
    val sessionKey: String,
    val username: String,
)

/** Service names rather than the domain enum, so the payload does not depend on its class shape. */
@Serializable
internal data class LoginSyncAck(
    val services: List<String>,
)
