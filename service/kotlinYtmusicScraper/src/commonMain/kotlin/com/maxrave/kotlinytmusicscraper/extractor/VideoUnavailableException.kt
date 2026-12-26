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

package com.maxrave.kotlinytmusicscraper.extractor

/**
 * YouTube itself answered that this video cannot be played, for example because it was removed.
 * Unlike a network error or a bot check, asking again gets the same answer, so the player can move
 * on to the next track instead of stopping (#3027).
 */
class VideoUnavailableException(
    videoId: String,
    reason: String?,
) : Exception("$videoId is unavailable: ${reason ?: "no reason given"}")

private val VIDEO_GONE_PHRASES =
    listOf("video is not available", "video unavailable", "video is unavailable", "video has been removed")

/**
 * True when YouTube's English reason names the video itself as gone, such as "Video unavailable"
 * or "This video is not available". A refusal aimed at the client or the session ("The page needs
 * to be reloaded", "content is not available on this app", "try again later", no reason) is false.
 */
internal fun namesVideoAsGone(message: String?): Boolean {
    val text = message?.lowercase() ?: return false
    return VIDEO_GONE_PHRASES.any { it in text } && "try again" !in text
}
