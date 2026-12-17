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
