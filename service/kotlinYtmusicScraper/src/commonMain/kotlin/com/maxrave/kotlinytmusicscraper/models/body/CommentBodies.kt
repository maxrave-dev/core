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

package com.maxrave.kotlinytmusicscraper.models.body

import com.maxrave.kotlinytmusicscraper.models.Context
import kotlinx.serialization.Serializable

/** `comment/create_comment`. The params come from the comment box of the page's comments header. */
@Serializable
data class CreateCommentBody(
    val context: Context,
    val createCommentParams: String,
    val commentText: String,
)

/** `comment/create_comment_reply`. The params come from the reply command of the comment answered. */
@Serializable
data class CreateCommentReplyBody(
    val context: Context,
    val createReplyParams: String,
    val commentText: String,
)

/** `comment/perform_comment_action`: like, dislike and their undo, each a token from the comment's toolbar. */
@Serializable
data class PerformCommentActionBody(
    val context: Context,
    val actions: List<String>,
)
