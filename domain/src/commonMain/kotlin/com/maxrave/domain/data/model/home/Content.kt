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

package com.maxrave.domain.data.model.home

import com.maxrave.domain.data.model.searchResult.songs.Album
import com.maxrave.domain.data.model.searchResult.songs.Artist
import com.maxrave.domain.data.model.searchResult.songs.Thumbnail
import com.maxrave.domain.data.model.streams.YouTubeWatchEndpoint
import com.maxrave.domain.data.type.HomeContentType

data class Content(
    val album: Album?,
    val artists: List<Artist>?,
    val description: String?,
    val isExplicit: Boolean?,
    val playlistId: String?,
    val browseId: String?,
    val thumbnails: List<Thumbnail>,
    val title: String,
    val videoId: String?,
    val views: String?,
    val durationSeconds: Int? = null,
    val radio: String? = null,
    /**
     * YouTube's `MUSIC_VIDEO_TYPE_*` for the track behind this card, or null when the shelf item
     * is not a track (artist, playlist, album) or carried no music config.
     */
    val videoType: String? = null,
    /**
     * YouTube marked this card as a broadcast on air right now. It only decorates the card: whether
     * playback treats a video as live is learned when its stream resolves (LiveStreamRegistry).
     */
    val isLive: Boolean = false,
    /**
     * Where the card's own play button points (YouTube's `thumbnailOverlay`): a song's radio, a
     * playlist, or an album's track list. Null for artists, which carry no play button, and for
     * cards built anywhere but Home.
     */
    val playEndpoint: YouTubeWatchEndpoint? = null,
) : HomeContentType