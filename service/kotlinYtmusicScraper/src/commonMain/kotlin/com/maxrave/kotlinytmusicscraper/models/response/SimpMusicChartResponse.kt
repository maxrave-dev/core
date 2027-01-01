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
data class SimpMusicChartResponse(
    @SerialName("data")
    val data: List<Data?>?,
    @SerialName("meta")
    val meta: Meta?,
    @SerialName("success")
    val success: Boolean?,
) {
    @Serializable
    data class Data(
        @SerialName("country")
        val country: String?,
        @SerialName("createdAt")
        val createdAt: String?,
        @SerialName("description")
        val description: String?,
        @SerialName("id")
        val id: String?,
        @SerialName("name")
        val name: String?,
        @SerialName("youtubePlaylistId")
        val youtubePlaylistId: String?,
        @SerialName("youtubeUrl")
        val youtubeUrl: String?,
    )

    @Serializable
    data class Meta(
        @SerialName("total")
        val total: Int?,
        @SerialName("weekEnd")
        val weekEnd: String?,
        @SerialName("weekStart")
        val weekStart: String?,
    )
}