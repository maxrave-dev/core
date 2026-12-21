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

package com.maxrave.media3.cast

import com.maxrave.common.MERGING_DATA_TYPE
import com.maxrave.domain.extension.now
import com.maxrave.domain.manager.DataStoreManager
import com.maxrave.domain.repository.StreamRepository
import com.maxrave.logger.Logger
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.flow.lastOrNull

/**
 * Resolves a receiver-reachable stream URL for a Cast device.
 *
 * A [com.maxrave.domain.data.player.GenericMediaItem.uri] only carries the raw videoId —
 * the real HTTP URL is normally resolved lazily inside the local ExoPlayer pipeline
 * (ResolvingDataSource), which a remote receiver can never reach. This resolver runs the
 * same [StreamRepository] chain up-front so the receiver gets a self-contained URL.
 * Cast playback is audio-only: video-prefixed media ids are stripped and only audio
 * formats are used.
 */
internal class CastStreamResolver(
    private val streamRepository: StreamRepository,
    private val dataStoreManager: DataStoreManager,
) {
    internal data class ResolvedStream(
        val url: String,
        val mimeType: String,
    )

    suspend fun resolve(mediaId: String): ResolvedStream? {
        val videoId = mediaId.removePrefix(MERGING_DATA_TYPE.VIDEO)
        streamRepository.getNewFormat(videoId).lastOrNull()?.let { format ->
            val cachedUrl = format.audioUrl
            if (cachedUrl != null && format.expiredTime > now()) {
                val is403 = streamRepository.is403Url(cachedUrl).firstOrNull() != false
                if (!is403) {
                    Logger.d(TAG, "Resolved $videoId from cached format")
                    return ResolvedStream(cachedUrl, normalizeMimeType(format.mimeType))
                }
            }
        }
        val freshUrl =
            streamRepository
                .getStream(
                    dataStoreManager,
                    videoId,
                    isDownloading = false,
                    isVideo = false,
                ).lastOrNull() ?: return null
        val mimeType = streamRepository.getNewFormat(videoId).lastOrNull()?.mimeType
        Logger.d(TAG, "Resolved $videoId from fresh extraction")
        return ResolvedStream(freshUrl, normalizeMimeType(mimeType))
    }

    suspend fun invalidate(mediaId: String) {
        streamRepository.invalidateFormat(mediaId.removePrefix(MERGING_DATA_TYPE.VIDEO))
    }

    private fun normalizeMimeType(mimeType: String?): String =
        mimeType
            ?.substringBefore(';')
            ?.trim()
            ?.takeIf { it.isNotBlank() && it.startsWith("audio/") }
            ?: DEFAULT_AUDIO_MIME_TYPE

    companion object {
        private const val TAG = "CastStreamResolver"

        /** Default Media Receiver renders song metadata correctly only with an audio MIME type. */
        private const val DEFAULT_AUDIO_MIME_TYPE = "audio/mp4"
    }
}
