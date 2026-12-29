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

import com.maxrave.common.ITAG
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

private const val WEB_REMIX_PLAYER_URL = "https://music.youtube.com/youtubei/v1/player"

/**
 * PipePipe asks WEB_REMIX for the Premium audio itags, and prefers all of its links to the main
 * client's. Without Premium, those links need a PO token (403 past the first bytes), so the streams
 * are taken out of the response and the main client's are used.
 */
internal fun withoutUnplayableWebRemixStreams(
    url: String,
    body: String,
): String {
    if (!url.startsWith(WEB_REMIX_PLAYER_URL)) return body
    val response = Json.parseToJsonElement(body).jsonObject
    val formats = response["streamingData"]?.jsonObject?.get("adaptiveFormats")?.jsonArray ?: return body
    val isPremium =
        formats.any { it.jsonObject["itag"]?.jsonPrimitive?.int in setOf(ITAG.AUDIO_OPUS_HIGH, ITAG.AUDIO_AAC_HIGH) }
    return if (isPremium) body else JsonObject(response - "streamingData").toString()
}
