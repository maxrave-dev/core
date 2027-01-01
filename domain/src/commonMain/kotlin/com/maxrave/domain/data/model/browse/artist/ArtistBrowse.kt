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

package com.maxrave.domain.data.model.browse.artist

import com.maxrave.domain.data.model.browse.album.Track
import com.maxrave.domain.data.model.searchResult.songs.Thumbnail
import com.maxrave.domain.data.model.streams.YouTubeWatchEndpoint

data class ArtistBrowse(
    val albums: Albums?,
    val channelId: String?,
    val description: String?,
    val name: String,
    val radioId: YouTubeWatchEndpoint?,
    val related: Related?,
    val shuffleId: YouTubeWatchEndpoint?,
    val singles: Singles?,
    val songs: Songs?,
    val video: List<ResultVideo>?,
    val featuredOn: List<ResultPlaylist>?,
    val videoList: String?,
    val subscribed: Boolean?,
    val subscribers: String?,
    val thumbnails: List<Thumbnail>?,
    val views: String?,
    // Artist name-logo image (hidden catalog) + its dominant color (hex); filled in separately.
    val nameLogoUrl: String? = null,
    val nameLogoColor: String? = null,
) {
    data class Videos(
        val video: List<Track> = emptyList(),
        val videoListParam: String? = null,
    )
}