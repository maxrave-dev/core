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

package com.maxrave.domain.data.model.comments

enum class CommentLikeState { NONE, LIKED, DISLIKED }

/**
 * One comment, or one reply, from YouTube Music's Comments tab. The action tokens and [replyParams]
 * are null when YouTube gave the request nothing to act with: signed out, or signed in to an
 * account without a channel.
 */
data class YouTubeComment(
    val id: String,
    val author: String,
    val authorAvatar: String?,
    val authorChannelId: String?,
    val isVerified: Boolean,
    val isCreator: Boolean,
    val text: String,
    /** "2 days ago", in the request's language. */
    val publishedTime: String,
    val likeCount: String,
    /** What the count reads once this account likes it ("4" → "5"); YouTube sends it ready. */
    val likeCountLiked: String,
    val likeState: CommentLikeState,
    val isHearted: Boolean,
    val isPinned: Boolean,
    /** "41 replies", in the request's language. */
    val repliesLabel: String?,
    val repliesToken: String?,
    val likeAction: String?,
    val unlikeAction: String?,
    val dislikeAction: String?,
    val undislikeAction: String?,
    val replyParams: String?,
    val replyPlaceholder: String?,
)

data class YouTubeCommentsHeader(
    /** "24,146 Comments" */
    val countText: String?,
    /** "24K" */
    val countShort: String?,
    /** Null when YouTube offers this request no comment box: signed out, or no channel. */
    val createParams: String?,
    val placeholder: String?,
    /** The signed-in account's own avatar, beside the comment box. */
    val userAvatar: String?,
)

/**
 * A page of comments or of replies. [header] comes with the first page. [nextToken]
 * loads the next page; on a replies page it is "Show more replies", labelled [nextLabel].
 */
data class YouTubeCommentsPage(
    val header: YouTubeCommentsHeader?,
    val comments: List<YouTubeComment>,
    val nextToken: String?,
    val nextLabel: String?,
)
