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

package com.maxrave.kotlinytmusicscraper.models.youtube

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
data class VideoDetails(
    @SerialName("allowRatings")
    val allowRatings: Boolean? = null,
    @SerialName("author")
    val author: String? = null,
    @SerialName("channelId")
    val channelId: String? = null,
    @SerialName("isCrawlable")
    val isCrawlable: Boolean? = null,
    @SerialName("isLiveContent")
    val isLiveContent: Boolean? = null,
    @SerialName("isOwnerViewing")
    val isOwnerViewing: Boolean? = null,
    @SerialName("isPrivate")
    val isPrivate: Boolean? = null,
    @SerialName("isUnpluggedCorpus")
    val isUnpluggedCorpus: Boolean? = null,
    @SerialName("keywords")
    val keywords: List<String>? = null,
    @SerialName("lengthSeconds")
    val lengthSeconds: String? = null,
    @SerialName("shortDescription")
    val shortDescription: String? = null,
    @SerialName("thumbnail")
    val thumbnail: Thumbnails? = null,
    @SerialName("title")
    val title: String? = null,
    @SerialName("videoId")
    val videoId: String? = null,
    @SerialName("viewCount")
    val viewCount: String? = null,
)