package com.maxrave.kotlinytmusicscraper

import com.maxrave.kotlinytmusicscraper.models.response.PlayerResponse

/**
 * True where PipePipe and BravePipe (JVM libraries) cannot run, so their extraction is ported here
 * instead ([YouTube.player]'s native branch). AVFoundation consumes the direct AAC/HLS it returns;
 * JVM/Android keep the libraries themselves.
 */
internal expect val playsNatively: Boolean

/**
 * Who solves the signature and `n` challenges of the WEB_REMIX links, as in Android's PipePipe tiers:
 * the on-device Faraday engine first (falling back to api.pipepipe.dev for anything it cannot solve,
 * the way PipePipe's `decodeBatch` does), or api.pipepipe.dev alone.
 */
internal enum class NativeCipher { LOCAL, API }

/**
 * PipePipe's WEB_REMIX supplement: every adaptive format of YouTube Music's own client, with playable
 * URLs, for a signed-in account. [decodedBy] names who solved the challenges ("local" or
 * "pipepipe.dev"), null when none needed solving.
 */
internal class WebRemixFormats(
    val formats: List<PlayerResponse.StreamingData.Format>,
    val decodedBy: String?,
)

/**
 * The WEB_REMIX supplement for [videoId], as PipePipe's `fetchWebRemixJsonPlayer` and
 * `extractDirectFormats` build it. Empty when there is nothing to add (signed out, no player
 * metadata, a refused response): PipePipe swallows those. Null when the links could not be decoded:
 * PipePipe's extraction throws then, and the whole tier fails.
 */
internal expect suspend fun webRemixFormats(
    ytMusic: Ytmusic,
    videoId: String,
    cipher: NativeCipher,
): WebRemixFormats?

/**
 * Android's `faradayDecoder.invalidate()`: a link from the local tier that the CDN rejected means its
 * player table is stale.
 */
internal expect suspend fun invalidateLocalCipher()
