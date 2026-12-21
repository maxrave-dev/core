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

package com.maxrave.kotlinytmusicscraper.models.simpmusic

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
data class Reactions(
    @SerialName("confused")
    val confused: Int?,
    @SerialName("eyes")
    val eyes: Int?,
    @SerialName("heart")
    val heart: Int?,
    @SerialName("hooray")
    val hooray: Int?,
    @SerialName("laugh")
    val laugh: Int?,
    @SerialName("rocket")
    val rocket: Int?,
    @SerialName("total_count")
    val totalCount: Int?,
    @SerialName("url")
    val url: String?,
    @SerialName("+1")
    val x1: Int?,
    @SerialName("-1")
    val x2: Int?,
)