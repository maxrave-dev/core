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

package com.maxrave.spotify.model.response.spotify

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
data class ClientTokenResponse(
    @SerialName("response_type")
    val responseType: String,
    @SerialName("granted_token")
    val grantedToken: GrantedToken
) {
    @Serializable
    data class GrantedToken(
        val token: String,
        @SerialName("expires_after_seconds")
        val expiresAfterSeconds: Int,
        @SerialName("refresh_after_seconds")
        val refreshAfterSeconds: Int,
        val domains: List<Domain>
    ) {
        @Serializable
        data class Domain(
            val domain: String
        )
    }
}