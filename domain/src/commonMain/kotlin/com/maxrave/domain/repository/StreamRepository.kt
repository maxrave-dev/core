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

package com.maxrave.domain.repository

import com.maxrave.domain.data.entities.NewFormatEntity
import com.maxrave.domain.data.model.browse.album.Track
import com.maxrave.domain.data.model.mediaService.SponsorSkipSegments
import com.maxrave.domain.manager.DataStoreManager
import com.maxrave.domain.utils.Resource
import kotlinx.coroutines.flow.Flow

interface StreamRepository {
    suspend fun insertNewFormat(newFormat: NewFormatEntity)

    fun getNewFormat(videoId: String): Flow<NewFormatEntity?>

    suspend fun getFormatFlow(videoId: String): Flow<NewFormatEntity?>

    suspend fun updateFormat(videoId: String)

    fun getStream(
        dataStoreManager: DataStoreManager,
        videoId: String,
        isDownloading: Boolean,
        isVideo: Boolean,
        muxed: Boolean = false, // m3u8 or mp4 (both contain audio and video)
        audioMimeType: String? = null, // Optional decoder capability, e.g. audio/mp4 on AVFoundation
        // The itag a partly cached song was stored in: asked for again instead of the quality the settings
        // and the network pick now, since a cache file must not hold two qualities.
        keepItag: Int? = null,
    ): Flow<String?>

    /**
     * False when this video's stored link was resolved on the other kind of network (Wi-Fi or mobile
     * data) and the two are set to different qualities: the caller then resolves a new link instead of
     * reusing it. True when nothing is known, which keeps a link stored by an earlier run in use.
     */
    suspend fun storedFormatFitsNetwork(
        dataStoreManager: DataStoreManager,
        videoId: String,
        isVideo: Boolean,
    ): Boolean

    fun initPlayback(
        playback: String,
        atr: String,
        watchTime: String,
        cpn: String,
        playlistId: String?,
    ): Flow<Pair<Int, Float>>

    fun updateWatchTimeFull(
        watchTime: String,
        cpn: String,
        playlistId: String?,
    ): Flow<Int>

    fun updateWatchTime(
        playbackTrackingVideostatsWatchtimeUrl: String,
        watchTimeList: ArrayList<Float>,
        cpn: String,
        playlistId: String?,
    ): Flow<Int>

    fun getSkipSegments(videoId: String): Flow<Resource<List<SponsorSkipSegments>>>

    fun getFullMetadata(videoId: String): Flow<Resource<Track>>

    fun is403Url(url: String): Flow<Boolean>

    suspend fun invalidateFormat(videoId: String)

    /**
     * Which extractor and cipher decoder produced this video's stream URLs, for the info sheet.
     *
     * Null until the video has actually been extracted in this run — it is not persisted, because it
     * describes one extraction rather than the format row, which outlives it in the cache.
     */
    fun getExtractSource(videoId: String): String?

    /**
     * An AAC stream for a LAN receiver (DLNA, Sonos, FCast), kept in memory only: unlike [getStream]
     * nothing is written to the format table this device plays from. With [itag] set (a refresh after
     * the link expired) only that itag is taken, so the receiver keeps reading the same file. Null when
     * there is no AAC rendition.
     */
    suspend fun getCastStream(
        videoId: String,
        itag: Int? = null,
        preferredAudioLanguage: String? = null,
    ): CastStream?
}

/** An AAC rendition handed to a LAN receiver through the cast proxy. */
data class CastStream(
    val url: String,
    val itag: Int,
    val contentLength: Long?,
    val mimeType: String,
    val durationMs: Long,
)
