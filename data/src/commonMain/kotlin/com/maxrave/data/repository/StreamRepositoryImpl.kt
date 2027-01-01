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

package com.maxrave.data.repository

import com.maxrave.common.ITAG
import com.maxrave.common.MERGING_DATA_TYPE
import com.maxrave.common.QUALITY
import com.maxrave.common.VIDEO_QUALITY
import com.maxrave.data.db.datasource.LocalDataSource
import com.maxrave.data.mapping.toSponsorSkipSegments
import com.maxrave.data.mapping.toTrack
import com.maxrave.domain.data.entities.NewFormatEntity
import com.maxrave.domain.data.model.browse.album.Track
import com.maxrave.domain.data.model.mediaService.SponsorSkipSegments
import com.maxrave.domain.data.player.LiveStreamRegistry
import com.maxrave.domain.data.player.UnavailableVideoRegistry
import com.maxrave.domain.extension.isBefore
import com.maxrave.domain.extension.now
import com.maxrave.domain.extension.plusSeconds
import com.maxrave.domain.manager.DataStoreManager
import com.maxrave.domain.repository.CastStream
import com.maxrave.domain.repository.StreamRepository
import com.maxrave.domain.utils.Resource
import com.maxrave.kotlinytmusicscraper.YouTube
import com.maxrave.kotlinytmusicscraper.extractor.VideoUnavailableException
import com.maxrave.kotlinytmusicscraper.models.MediaType
import com.maxrave.kotlinytmusicscraper.models.response.PlayerResponse
import com.maxrave.logger.Logger
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.withContext
import com.maxrave.data.network.isOnMeteredNetwork
import com.maxrave.domain.manager.NetworkPrefs
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update

internal class StreamRepositoryImpl(
    private val localDataSource: LocalDataSource,
    private val youTube: YouTube,
    /** The watch: AAC is what its audio chip can play by itself. */
    private val aacOnly: Boolean = false,
) : StreamRepository {
    /**
     * The quality the links stored in a song's row were resolved for, so a quality changed on the same
     * network is caught too: under the videoId the audio itag it asked for, under the video-prefixed id
     * the video itag. Recorded from the itags the request was made with, never from settings read again
     * after it (they may have changed while it ran).
     */
    private val resolvedQuality = MutableStateFlow<Map<String, String>>(emptyMap())

    private suspend fun qualityFor(
        dataStoreManager: DataStoreManager,
        isVideo: Boolean,
        metered: Boolean,
    ): String =
        if (isVideo) {
            "v:" + videoItagFor(videoQualityLabel(dataStoreManager, metered))
        } else {
            "a:" + QUALITY.itagOf(audioQualityLabel(dataStoreManager, metered))
        }

    /** The video itag a "Video" quality label asks for. */
    private fun videoItagFor(label: String): Int = VIDEO_QUALITY.itags.getOrNull(VIDEO_QUALITY.items.indexOf(label)) ?: ITAG.VIDEO_360P

    init {
        // iOS learns the network from a path monitor that answers a moment after it starts.
        isOnMeteredNetwork()
    }

    /** The audio label in use on the current network: the mobile-data one when set and the network is metered. */
    private suspend fun audioQualityLabel(
        dataStoreManager: DataStoreManager,
        metered: Boolean,
    ): String =
        dataStoreManager.getString(NetworkPrefs.MOBILE_QUALITY).first()?.takeIf { metered && it.isNotEmpty() }
            ?: dataStoreManager.quality.first()

    private suspend fun videoQualityLabel(
        dataStoreManager: DataStoreManager,
        metered: Boolean,
    ): String =
        dataStoreManager.getString(NetworkPrefs.MOBILE_VIDEO_QUALITY).first()?.takeIf { metered && it.isNotEmpty() }
            ?: dataStoreManager.videoQuality.first()

    override suspend fun storedFormatFitsNetwork(
        dataStoreManager: DataStoreManager,
        videoId: String,
        isVideo: Boolean,
    ): Boolean {
        val key = if (isVideo) "${MERGING_DATA_TYPE.VIDEO}$videoId" else videoId
        val now = isOnMeteredNetwork()
        val wanted = qualityFor(dataStoreManager, isVideo, now)
        // Unknown after a restart (the map lives in memory): the stored row answers by its own itag.
        val stored = resolvedQuality.value[key] ?: return storedRowMatches(dataStoreManager, videoId, isVideo, now)
        return stored == wanted
    }

    /**
     * The song's stored row carries the itag of the link it holds: it fits when that is the itag the
     * current choice asks for (or its 256 kbps twin), whatever the choice was when it was resolved.
     * A link from a fallback stream fails this and is resolved once more, after which the map knows it.
     */
    private suspend fun storedRowMatches(
        dataStoreManager: DataStoreManager,
        videoId: String,
        isVideo: Boolean,
        metered: Boolean,
    ): Boolean {
        val row = localDataSource.getNewFormat(videoId) ?: return false
        return if (isVideo) {
            val wanted = videoItagFor(videoQualityLabel(dataStoreManager, metered))
            row.videoUrl?.let { url -> Regex("[?&]itag=(\\d+)").find(url)?.groupValues?.get(1)?.toIntOrNull() } == wanted
        } else {
            val wanted = QUALITY.itagOf(audioQualityLabel(dataStoreManager, metered))
            row.itag == wanted || row.itag == ITAG.highQualityTwinOf(wanted)
        }
    }
    override suspend fun insertNewFormat(newFormat: NewFormatEntity) =
        withContext(Dispatchers.IO) {
            localDataSource.insertNewFormat(newFormat)
        }

    override fun getNewFormat(videoId: String): Flow<NewFormatEntity?> = flow { emit(localDataSource.getNewFormat(videoId)) }.flowOn(Dispatchers.Main)

    override suspend fun getFormatFlow(videoId: String) = localDataSource.getNewFormatAsFlow(videoId)

    override fun getExtractSource(videoId: String): String? = youTube.getExtractSource(videoId)

    override suspend fun getCastStream(
        videoId: String,
        itag: Int?,
        preferredAudioLanguage: String?,
    ): CastStream? {
        val response =
            youTube
                .player(videoId, preferredAudioLanguage = preferredAudioLanguage)
                .getOrElse {
                    Logger.w("Stream", "$videoId: cast stream failed: ${it.message}")
                    return null
                }.second
        if (response.videoDetails?.isLive == true) return null
        val formats = response.streamingData?.adaptiveFormats.orEmpty().filter { it.isAudio && !it.url.isNullOrEmpty() }
        val wanted = if (itag != null) listOf(itag) else CAST_AAC_ITAGS
        val format = wanted.firstNotNullOfOrNull { want -> formats.firstOrNull { it.itag == want } } ?: return null
        Logger.i("Stream", "$videoId: cast stream itag ${format.itag}")
        return CastStream(
            url = format.url ?: return null,
            itag = format.itag,
            contentLength = format.contentLength,
            mimeType = format.mimeType.substringBefore(';').ifBlank { "audio/mp4" },
            durationMs = (response.videoDetails?.lengthSeconds?.toLongOrNull() ?: 0L) * 1000,
        )
    }

    override suspend fun updateFormat(videoId: String) {
        localDataSource.getNewFormat(videoId)?.let { oldFormat ->
            Logger.d("Stream", "oldFormatExpired: ${oldFormat.expiredTime}")
            Logger.d("Stream", "now: ${now()}")
            Logger.d("Stream", "isExpired: ${oldFormat.expiredTime.isBefore(now())}")
            if (oldFormat.expiredTime.isBefore(now())) {
                youTube
                    .player(videoId)
                    .onSuccess { triple ->
                        val response = triple.second
                        localDataSource.updateNewFormat(
                            oldFormat.copy(
                                expiredTime = now().plusSeconds(response.streamingData?.expiresInSeconds?.toLong() ?: 0L),
                                playbackTrackingVideostatsPlaybackUrl =
                                    response.playbackTracking?.videostatsPlaybackUrl?.baseUrl?.replace(
                                        "https://s.youtube.com",
                                        "https://music.youtube.com",
                                    ),
                                playbackTrackingAtrUrl =
                                    response.playbackTracking?.atrUrl?.baseUrl?.replace(
                                        "https://s.youtube.com",
                                        "https://music.youtube.com",
                                    ),
                                playbackTrackingVideostatsWatchtimeUrl =
                                    response.playbackTracking?.videostatsWatchtimeUrl?.baseUrl?.replace(
                                        "https://s.youtube.com",
                                        "https://music.youtube.com",
                                    ),
                                cpn = triple.first,
                            ),
                        )
                        Logger.w("UpdateFormat", "Updated format for $videoId")
                    }.onFailure { throwable ->
                        Logger.e("UpdateFormat", "Error: ${throwable.message}")
                    }
            }
        }
    }

    override fun getStream(
        dataStoreManager: DataStoreManager,
        videoId: String,
        isDownloading: Boolean,
        isVideo: Boolean,
        muxed: Boolean,
        audioMimeType: String?,
        keepItag: Int?,
    ): Flow<String?> =
        flow {
            val wantedMimeType = audioMimeType ?: "audio/mp4".takeIf { aacOnly }
            // Playback on mobile data takes the mobile-data quality when one is set (Media quality page).
            val metered = !isDownloading && isOnMeteredNetwork()
            val itag =
                when {
                    keepItag != null && !isVideo -> keepItag
                    isDownloading -> QUALITY.itagOf(dataStoreManager.downloadQuality.first())
                    else -> QUALITY.itagOf(audioQualityLabel(dataStoreManager, metered))
                }
            val videoItag =
                if (!muxed) {
                    if (keepItag != null && isVideo) {
                        keepItag
                    } else {
                        videoItagFor(
                            if (isDownloading) {
                                dataStoreManager.videoDownloadQuality.first()
                            } else {
                                videoQualityLabel(dataStoreManager, metered)
                            },
                        )
                    }
                } else {
                    ITAG.MUXED_360P
                }
            youTube
                .player(
                    videoId,
                    noLogIn = muxed,
                    preferredAudioLanguage = dataStoreManager.preferredAudioLanguage.first(),
                )
                .onSuccess { data ->
                    UnavailableVideoRegistry.recordAvailability(videoId, unavailable = false)
                    val response = data.second
                    val isLive = response.videoDetails?.isLive == true
                    LiveStreamRegistry.recordLiveStatus(videoId, isLive)
                    // The song row follows, so the LIVE badge and the download gate know too —
                    // including when a broadcast has ended and its recording downloads normally.
                    localDataSource.updateSongLiveStatus(videoId, isLive)
                    if (isLive && isDownloading) {
                        // Nothing to save: handing an endless HLS playlist to a downloader stores
                        // the playlist text as if it were the song. Emitting nothing fails the
                        // download where the caller resolves its URL.
                        Logger.i("Stream", "$videoId: live stream, refusing download")
                        return@onSuccess
                    }
                    if (isLive) {
                        // A live broadcast plays from its HLS playlist alone, so none of the itag
                        // choice below applies. Nothing about it goes into the format table either:
                        // the playlist URL is good for a few hours and the broadcast may be over by
                        // the next run, so every play resolves it afresh — and the players learn
                        // that it is live from LiveStreamRegistry, recorded just above.
                        val liveHlsUrl = response.streamingData?.hlsManifestUrl
                        Logger.i("Stream", "$videoId: live stream, HLS URL ${if (liveHlsUrl == null) "missing" else "found"}")
                        emit(liveHlsUrl)
                        return@onSuccess
                    }
                    Logger.d(
                        "Stream",
                        response.streamingData
                            ?.formats
                            ?.map { it.itag }
                            .toString() + " " +
                            response.streamingData
                                ?.adaptiveFormats
                                ?.map { it.itag }
                                .toString(),
                    )
                    val formatList = mutableListOf<PlayerResponse.StreamingData.Format>()
                    formatList.addAll(
                        response.streamingData?.formats?.filter { it.url.isNullOrEmpty().not() } ?: emptyList(),
                    )
                    formatList.addAll(
                        response.streamingData?.adaptiveFormats?.filter { it.url.isNullOrEmpty().not() }
                            ?: emptyList(),
                    )
                    val videoFormat =
                        formatList.find { it.itag == videoItag }
                            ?: formatList.find { it.itag == ITAG.VIDEO_720P }
                            ?: formatList.find { it.itag == ITAG.VIDEO_360P }
                            ?: formatList.find { !it.isAudio && it.url.isNullOrEmpty().not() }
                    val audioTwinItag = ITAG.highQualityTwinOf(itag)
                    // Only a caller that names a decodable audio type (iOS/AVFoundation) narrows the choice;
                    // with none, Android and Desktop pick exactly as before.
                    val compatibleAudio = if (wantedMimeType == null) formatList else
                        formatList.filter { it.isAudio && it.mimeType?.startsWith(wantedMimeType) == true }
                    val audioFormat =
                        if (wantedMimeType == null) {
                            formatList.find { it.itag == itag } ?: if (audioTwinItag != null) {
                                formatList.find { it.itag == audioTwinItag }
                            } else {
                                formatList.find { it.isAudio && it.url.isNullOrEmpty().not() }
                            }
                        } else {
                            // The Opus itags the settings name are not AAC, so each step maps to its AAC
                            // rendition: Low 139 (~48 kbps), Medium 140 (~128 kbps), High 141 (256 kbps).
                            // Missing that one, the stream nearest the step's rate is taken, so a
                            // non-Premium "High" lands on 140 and a "Low" never jumps to the top rate.
                            val aacItag = ITAG.aacStepOf(itag)
                            val targetBps = ITAG.aacKbpsOf(itag) * 1000
                            compatibleAudio.find { it.itag == aacItag }
                                ?: compatibleAudio
                                    .filter { it.url.isNullOrEmpty().not() }
                                    .minByOrNull { kotlin.math.abs((it.bitrate ?: 0) - targetBps) }
                        }
                    var format =
                        if (isVideo) {
                            videoFormat
                        } else {
                            audioFormat
                        }
                    if (format == null && audioMimeType != null && !isVideo && !muxed) {
                        format = compatibleAudio.maxByOrNull { it.bitrate ?: 0 }
                        if (format == null) { emit(null); return@onSuccess }
                    }
                    if (format == null) {
                        format =
                            if (isVideo || muxed) {
                                formatList.lastOrNull { it.url.isNullOrEmpty().not() }
                            } else {
                                // Many music videos have no 256 kbps sound: step down to the best there is. A stream with
                                // sound and picture (HLS among them) only when no sound file is left, and never a
                                // picture-only one, which is silent as a song (#3168).
                                formatList.filter { it.isAudio }.maxByOrNull { it.bitrate }
                                    ?: response.streamingData?.formats?.lastOrNull { it.url.isNullOrEmpty().not() }
                            }
                        if (format == null && !isVideo && !muxed) {
                            emit(null)
                            return@onSuccess
                        }
                    }
                    if (muxed) {
                        format = formatList
                            .filter {
                                val url = it.url
                                url != null && youTube.isManifestUrl(url)
                            }.maxByOrNull { it.width ?: 0 } ?: formatList.find { it.itag == videoItag }
                    }
                    // One line per resolved stream and never the URL: a googlevideo URL carries the
                    // listener's IP address.
                    Logger.i(
                        "Stream",
                        "$videoId: ${data.third}, itag ${format?.itag} ${format?.mimeType?.substringBefore(';')}" +
                            (if (muxed) ", HLS" else "") +
                            ", expires in ${response.streamingData?.expiresInSeconds}s",
                    )
                    val durationSecond = response.videoDetails?.lengthSeconds?.toIntOrNull()
                    // AutoMix metadata from Tidal. What an earlier lookup found is kept: it is never asked
                    // for again and never wiped by a failed lookup, which is what a 429 used to do on every
                    // re-resolution. Asked only while AutoMix (crossfade on Auto) is on, the one thing that
                    // uses it.
                    val stored = if (isVideo) null else localDataSource.getNewFormat(videoId)
                    var tidalBpm: Int? = stored?.bpm
                    var tidalMusicKey: String? = stored?.musicKey
                    var tidalKeyScale: String? = stored?.keyScale
                    val autoMixOn =
                        dataStoreManager.crossfadeEnabled.first() == DataStoreManager.TRUE &&
                            dataStoreManager.crossfadeDuration.first() == DataStoreManager.CROSSFADE_DURATION_AUTO
                    if (tidalBpm == null && autoMixOn && !isVideo && durationSecond != null && data.third == MediaType.Song) {
                        val title = response.videoDetails?.title ?: ""
                        val author = response.videoDetails?.author ?: ""
                        val q =
                            "$title $author"
                                .replace(
                                    Regex("\\((feat\\.|ft.|cùng với|con|mukana|com|avec|合作音乐人: ) "),
                                    " ",
                                ).replace(
                                    Regex("( và | & | и | e | und |, |和| dan)"),
                                    " ",
                                ).replace("  ", " ")
                                .replace(Regex("([()])"), "")
                                .replace(".", " ")
                                .replace("  ", " ")
                        Logger.d("Stream", "Search Tidal metadata for: $q")
                        youTube
                            .searchTidalMetadata(q, durationSecond)
                            .onSuccess { metadata ->
                                Logger.d("Stream", "Tidal metadata: $metadata")
                                tidalBpm = metadata.bpm
                                tidalMusicKey = metadata.musicKey
                                tidalKeyScale = metadata.keyScale
                            }.onFailure {
                                Logger.e("Stream", "Tidal metadata error: ${it.message}", it)
                            }
                    }
                    insertNewFormat(
                        NewFormatEntity(
                            videoId = if (VIDEO_QUALITY.itags.contains(format?.itag)) "${MERGING_DATA_TYPE.VIDEO}$videoId" else videoId,
                            itag = format?.itag ?: itag,
                            mimeType =
                                Regex("""([^;]+);\s*codecs=["']([^"']+)["']""")
                                    .find(
                                        format?.mimeType ?: "",
                                    )?.groupValues
                                    ?.getOrNull(1) ?: format?.mimeType ?: "",
                            codecs =
                                Regex("""([^;]+);\s*codecs=["']([^"']+)["']""")
                                    .find(
                                        format?.mimeType ?: "",
                                    )?.groupValues
                                    ?.getOrNull(2) ?: format?.mimeType ?: "",
                            bitrate = format?.bitrate,
                            sampleRate = format?.audioSampleRate,
                            contentLength = format?.contentLength,
                            loudnessDb =
                                response.playerConfig
                                    ?.audioConfig
                                    ?.loudnessDb
                                    ?.toFloat(),
                            lengthSeconds = response.videoDetails?.lengthSeconds?.toInt(),
                            playbackTrackingVideostatsPlaybackUrl =
                                response.playbackTracking?.videostatsPlaybackUrl?.baseUrl?.replace(
                                    "https://s.youtube.com",
                                    "https://music.youtube.com",
                                ),
                            playbackTrackingAtrUrl =
                                response.playbackTracking?.atrUrl?.baseUrl?.replace(
                                    "https://s.youtube.com",
                                    "https://music.youtube.com",
                                ),
                            playbackTrackingVideostatsWatchtimeUrl =
                                response.playbackTracking?.videostatsWatchtimeUrl?.baseUrl?.replace(
                                    "https://s.youtube.com",
                                    "https://music.youtube.com",
                                ),
                            cpn = data.first,
                            expiredTime = now().plusSeconds(response.streamingData?.expiresInSeconds?.toLong() ?: 0L),
                            audioUrl = if (muxed) response.streamingData?.hlsManifestUrl else format?.url,
                            videoUrl = if (muxed) response.streamingData?.hlsManifestUrl else videoFormat?.url,
                            bpm = tidalBpm,
                            musicKey = tidalMusicKey,
                            keyScale = tidalKeyScale,
                        ),
                    )
                    // Recorded with the row it describes, so a failed resolution never vouches for an older link.
                    // Only the song's own row: besides its audio link it carries the video link the player
                    // reads (the video-prefixed row is never played from), so it answers for both keys. A
                    // download writes the same row with its own quality, so it is recorded too.
                    if (!VIDEO_QUALITY.itags.contains(format?.itag)) {
                        // Bounded: one entry per video played this run is plenty to remember.
                        resolvedQuality.update {
                            (if (it.size > 500) emptyMap() else it) + (videoId to "a:$itag") + ("${MERGING_DATA_TYPE.VIDEO}$videoId" to "v:$videoItag")
                        }
                    }
                    if (data.first != null) {
                        emit(
                            if (muxed) {
                                response.streamingData?.hlsManifestUrl
                            } else {
                                format?.url?.let { url ->
                                    if (youTube.isManifestUrl(url)) {
                                        url.plus("&cpn=${data.first}")
                                    } else {
                                        url.plus("&cpn=${data.first}&range=0-${format.contentLength ?: 10000000}")
                                    }
                                }
                            },
                        )
                    } else {
                        emit(
                            if (muxed) {
                                response.streamingData?.hlsManifestUrl
                            } else {
                                format?.url?.let { url ->
                                    if (youTube.isManifestUrl(url)) {
                                        url
                                    } else {
                                        url.plus("&range=0-${format.contentLength ?: 10000000}")
                                    }
                                }
                            },
                        )
                    }
                }.onFailure {
                    it.printStackTrace()
                    Logger.e("Stream", "Error: ${it.message}")
                    // Only a stream that resolves clears the mark: a network error or a cancelled
                    // lookup says nothing about the video.
                    if (it is VideoUnavailableException) UnavailableVideoRegistry.recordAvailability(videoId, unavailable = true)
                    emit(null)
                }
        }.flowOn(Dispatchers.IO)

    override fun initPlayback(
        playback: String,
        atr: String,
        watchTime: String,
        cpn: String,
        playlistId: String?,
    ): Flow<Pair<Int, Float>> =
        flow {
            youTube
                .initPlayback(playback, atr, watchTime, cpn, playlistId)
                .onSuccess { response ->
                    emit(response)
                }.onFailure {
                    Logger.e("InitPlayback", "Error: ${it.message}")
                    emit(Pair(0, 0f))
                }
        }.flowOn(Dispatchers.IO)

    override fun updateWatchTimeFull(
        watchTime: String,
        cpn: String,
        playlistId: String?,
    ): Flow<Int> =
        flow {
            runCatching {
                youTube
                    .updateWatchTimeFull(watchTime, cpn, playlistId)
                    .onSuccess { response ->
                        emit(response)
                    }.onFailure {
                        it.printStackTrace()
                        emit(0)
                    }
            }
        }.flowOn(Dispatchers.IO)

    override fun updateWatchTime(
        playbackTrackingVideostatsWatchtimeUrl: String,
        watchTimeList: ArrayList<Float>,
        cpn: String,
        playlistId: String?,
    ): Flow<Int> =
        flow {
            runCatching {
                youTube
                    .updateWatchTime(
                        playbackTrackingVideostatsWatchtimeUrl,
                        watchTimeList,
                        cpn,
                        playlistId,
                    ).onSuccess { response ->
                        emit(response)
                    }.onFailure {
                        it.printStackTrace()
                        emit(0)
                    }
            }
        }.flowOn(Dispatchers.IO)

    override fun getSkipSegments(videoId: String): Flow<Resource<List<SponsorSkipSegments>>> =
        flow {
            youTube
                .getSkipSegments(videoId)
                .onSuccess { data ->
                    emit(Resource.Success(data.map { it.toSponsorSkipSegments() }))
                }.onFailure {
                    emit(Resource.Error(it.message ?: "Unknown error"))
                }
        }.flowOn(Dispatchers.IO)

    override fun getFullMetadata(videoId: String): Flow<Resource<Track>> =
        flow {
            Logger.w("getFullMetadata", "videoId: $videoId")
            youTube
                .getFullMetadata(videoId)
                .onSuccess {
                    emit(Resource.Success(it.toTrack()))
                }.onFailure {
                    Logger.e("getFullMetadata", "Error: ${it.message}")
                    emit(Resource.Error(it.message ?: "Unknown error"))
                }
        }.flowOn(Dispatchers.IO)

    override fun is403Url(url: String) = flow { emit(youTube.is403Url(url)) }.flowOn(Dispatchers.IO)

    override suspend fun invalidateFormat(videoId: String) {
        withContext(Dispatchers.IO) {
            localDataSource.getNewFormat(videoId)?.let { format ->
                Logger.d("Stream", "Invalidating cached format for $videoId")
                localDataSource.updateNewFormat(
                    format.copy(expiredTime = now().plusSeconds(-1)),
                )
            }
        }
    }
}

/** AAC renditions every DLNA, Sonos and FCast receiver plays: 256 kbps (Premium), then 128 kbps. */
private val CAST_AAC_ITAGS = listOf(141, 140)
