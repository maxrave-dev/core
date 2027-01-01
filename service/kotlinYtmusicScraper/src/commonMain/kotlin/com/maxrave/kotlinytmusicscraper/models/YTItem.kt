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

package com.maxrave.kotlinytmusicscraper.models

import com.maxrave.kotlinytmusicscraper.models.response.LikeStatus

sealed class YTItem {
    abstract val id: String
    abstract val title: String
    abstract val thumbnail: String
    abstract val explicit: Boolean
    abstract val shareLink: String
    abstract val type: YTItemType
}

data class Artist(
    val name: String,
    val id: String?,
)

data class Album(
    val name: String,
    val id: String,
)

data class SongItem(
    override val id: String,
    override val title: String,
    val artists: List<Artist>,
    val album: Album? = null,
    val duration: Int? = null,
    override val thumbnail: String,
    override val explicit: Boolean = false,
    val endpoint: WatchEndpoint? = null,
    val thumbnails: Thumbnails? = null,
    val badges: List<SongBadges>? = null,
    val likeStatus: LikeStatus = LikeStatus.INDIFFERENT,
    val setVideoId: String? = null,
    /**
     * YouTube's own `MUSIC_VIDEO_TYPE_*` for this track, or null when the response carried no
     * music config. Null is "not stated", not "audio" — see `MusicVideoType` in core/domain.
     */
    val musicVideoType: String? = null,
    /**
     * The other rendition of this recording — the song for a music video, or the reverse — when
     * YouTube shipped one alongside it in a queue. Only a logged-in client is sent these.
     */
    val counterpart: SongItem? = null,
    /** A broadcast on air right now, from the row's LIVE chip. False also means "the row did not say". */
    val isLive: Boolean = false,
) : YTItem() {
    override val shareLink: String
        get() = "https://simpmusic.org/app/watch?v=$id"
    override val type: YTItemType
        get() = YTItemType.SONG

    sealed class SongBadges {
        data object Explicit : SongBadges()

        data object Remix : SongBadges()
    }
}

data class VideoItem(
    override val id: String,
    override val title: String,
    override val thumbnail: String,
    override val explicit: Boolean = false,
    val endpoint: WatchEndpoint? = null,
    val thumbnails: Thumbnails? = null,
    val artists: List<Artist>,
    val album: Album? = null,
    val duration: Int? = null,
    val view: String? = null,
    val likeStatus: LikeStatus = LikeStatus.INDIFFERENT,
    val setVideoId: String? = null,
    /** See [SongItem.musicVideoType]. */
    val musicVideoType: String? = null,
    /** See [SongItem.isLive]. */
    val isLive: Boolean = false,
) : YTItem() {
    override val shareLink: String
        get() = "https://simpmusic.org/app/watch?v=$id"
    override val type: YTItemType
        get() = YTItemType.VIDEO
}

data class AlbumItem(
    val browseId: String,
    val playlistId: String,
    override val id: String = browseId,
    override val title: String,
    val artists: List<Artist>?,
    val year: Int? = null,
    val isSingle: Boolean = false,
    override val thumbnail: String,
    override val explicit: Boolean = false,
) : YTItem() {
    override val shareLink: String
        get() = "https://simpmusic.org/app/playlist?list=$playlistId"
    override val type: YTItemType
        get() = YTItemType.ALBUM
}

data class PlaylistItem(
    override val id: String,
    override val title: String,
    val author: Artist?,
    val songCountText: String?,
    override val thumbnail: String,
    val playEndpoint: WatchEndpoint?,
    val shuffleEndpoint: WatchEndpoint,
    val radioEndpoint: WatchEndpoint? = null,
) : YTItem() {
    override val explicit: Boolean
        get() = false
    override val shareLink: String
        get() = "https://simpmusic.org/app/playlist?list=$id"
    override val type: YTItemType
        get() = YTItemType.PLAYLIST
}

data class ArtistItem(
    override val id: String,
    override val title: String,
    override val thumbnail: String,
    val shuffleEndpoint: WatchEndpoint?,
    val radioEndpoint: WatchEndpoint?,
    val subscribers: String? = null,
) : YTItem() {
    override val explicit: Boolean
        get() = false
    override val shareLink: String
        get() = "https://simpmusic.org/app/channel/$id"
    override val type: YTItemType
        get() = YTItemType.ARTIST
}

enum class YTItemType {
    SONG,
    VIDEO,
    ALBUM,
    PLAYLIST,
    ARTIST,
}