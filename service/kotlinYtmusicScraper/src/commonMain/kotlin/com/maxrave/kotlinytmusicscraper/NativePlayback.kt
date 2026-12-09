package com.maxrave.kotlinytmusicscraper

import com.maxrave.kotlinytmusicscraper.models.YouTubeClient

/** AVFoundation consumes direct AAC/HLS; JVM/Android keep their existing extractor. */
internal expect fun nativePlaybackClient(): YouTubeClient?

/**
 * The Premium 256 kbps audio renditions (141 AAC, 774 Opus) for a signed-in account, with playable
 * URLs, from YouTube Music's own client. Only the native path calls it; JVM/Android get these from
 * PipePipe's WEB_REMIX supplement instead.
 */
internal expect suspend fun premiumAudioFormats(
    ytMusic: Ytmusic,
    videoId: String,
): List<com.maxrave.kotlinytmusicscraper.models.response.PlayerResponse.StreamingData.Format>
