package com.maxrave.kotlinytmusicscraper

import com.maxrave.kotlinytmusicscraper.models.YouTubeClient

internal actual fun nativePlaybackClient(): YouTubeClient? = null

internal actual suspend fun premiumAudioFormats(
    ytMusic: Ytmusic,
    videoId: String,
): List<com.maxrave.kotlinytmusicscraper.models.response.PlayerResponse.StreamingData.Format> = emptyList()
