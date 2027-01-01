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
data class PipedResponse(
    val audioStreams: List<AudioStream>,
    val videoStreams: List<AudioStream>,
    @SerialName("category")
    val category: String?,
    @SerialName("description")
    val description: String?,
    @SerialName("dislikes")
    val dislikes: Int?,
    @SerialName("duration")
    val duration: Int?,
    @SerialName("proxyUrl")
    val proxyUrl: String?,
    @SerialName("tags")
    val tags: List<String>?,
    @SerialName("thumbnailUrl")
    val thumbnailUrl: String?,
    @SerialName("title")
    val title: String?,
    @SerialName("uploadDate")
    val uploadDate: String?,
    @SerialName("uploader")
    val uploader: String?,
    @SerialName("uploaderAvatar")
    val uploaderAvatar: String?,
    @SerialName("uploaderSubscriberCount")
    val uploaderSubscriberCount: Int?,
    @SerialName("uploaderUrl")
    val uploaderUrl: String?,
    @SerialName("uploaderVerified")
    val uploaderVerified: Boolean?,
    @SerialName("views")
    val views: Int?,
    @SerialName("visibility")
    val visibility: String?,
    val dash: String?,
    val hls: String?,
) {
    @Serializable
    data class AudioStream(
        val itag: Int,
        val url: String,
        val bitrate: Int,
        val format: String,
        val quality: String,
        val mimeType: String?,
        val codec: String?,
        val audioTrackId: String?,
        val audioTrackName: String?,
        val audioTrackType: String?,
        val audioTrackLocale: String?,
        val videoOnly: Boolean,
        val initStart: Int,
        val initEnd: Int,
        val indexStart: Int,
        val indexEnd: Int,
        val width: Int,
        val height: Int,
        val fps: Int,
        val contentLength: Int,
    )
}