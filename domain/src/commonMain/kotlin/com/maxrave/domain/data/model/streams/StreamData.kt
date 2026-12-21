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

package com.maxrave.domain.data.model.streams

data class StreamData(
    val audioStreams: List<AudioStream>?,
    val category: String?,
    val chapters: List<Any>?,
    val dash: Any,
    val description: String?,
    val dislikes: Int?,
    val duration: Int?,
    val hls: String?,
    val lbryId: Any?,
    val license: String?,
    val likes: Int?,
    val livestream: Boolean?,
    val previewFrames: List<PreviewFrame?>?,
    val proxyUrl: String?,
    val relatedStreams: List<RelatedStream?>?,
    val subtitles: List<Any>?,
    val tags: List<String>?,
    val thumbnailUrl: String?,
    val title: String?,
    val uploadDate: String?,
    val uploader: String?,
    val uploaderAvatar: String?,
    val uploaderSubscriberCount: Int?,
    val uploaderUrl: String?,
    val uploaderVerified: Boolean?,
    val videoStreams: List<VideoStream?>?,
    val views: Int?,
    val visibility: String?,
)