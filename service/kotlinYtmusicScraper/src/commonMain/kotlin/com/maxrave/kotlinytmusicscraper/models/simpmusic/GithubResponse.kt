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
data class GithubResponse(
    @SerialName("assets")
    val assets: List<Asset?>?,
    @SerialName("assets_url")
    val assetsUrl: String?,
    @SerialName("author")
    val author: Author?,
    @SerialName("body")
    val body: String?,
    @SerialName("created_at")
    val createdAt: String?,
    @SerialName("draft")
    val draft: Boolean?,
    @SerialName("html_url")
    val htmlUrl: String?,
    @SerialName("id")
    val id: Int?,
    @SerialName("name")
    val name: String?,
    @SerialName("node_id")
    val nodeId: String?,
    @SerialName("prerelease")
    val prerelease: Boolean?,
    @SerialName("published_at")
    val publishedAt: String?,
    @SerialName("reactions")
    val reactions: Reactions?,
    @SerialName("tag_name")
    val tagName: String?,
    @SerialName("tarball_url")
    val tarballUrl: String?,
    @SerialName("target_commitish")
    val targetCommitish: String?,
    @SerialName("upload_url")
    val uploadUrl: String?,
    @SerialName("url")
    val url: String?,
    @SerialName("zipball_url")
    val zipballUrl: String?,
)