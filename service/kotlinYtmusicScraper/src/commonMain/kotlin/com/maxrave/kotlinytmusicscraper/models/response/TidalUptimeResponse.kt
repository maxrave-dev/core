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

package com.maxrave.kotlinytmusicscraper.models.response

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
data class TidalUptimeResponse(
    @SerialName("lastUpdated")
    val lastUpdated: String? = null,
    @SerialName("api")
    val api: List<Server> = emptyList(),
    @SerialName("streaming")
    val streaming: List<Server> = emptyList(),
    @SerialName("down")
    val down: List<DownServer> = emptyList(),
) {
    @Serializable
    data class Server(
        @SerialName("url")
        val url: String,
        @SerialName("version")
        val version: String? = null,
    )

    @Serializable
    data class DownServer(
        @SerialName("url")
        val url: String,
        @SerialName("status")
        val status: Int? = null,
        @SerialName("error")
        val error: String? = null,
    )
}
