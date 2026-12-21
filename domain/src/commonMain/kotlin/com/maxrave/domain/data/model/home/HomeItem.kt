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

import com.maxrave.domain.data.model.searchResult.songs.Thumbnail
import com.maxrave.domain.data.model.streams.YouTubeWatchEndpoint

data class HomeItem(
    val contents: List<Content?>,
    val title: String,
    val subtitle: String? = null,
    val thumbnail: List<Thumbnail>? = null,
    val channelId: String? = null,
    val moreEndpoint: MoreEndpoint? = null,
    /**
     * Rows YouTube stacks per column (`numItemsPerColumn`). It is set on song-list shelves only
     * (Quick picks, Heard in Shorts, Trending songs) and null on every card shelf.
     */
    val itemsPerColumn: Int? = null,
    /**
     * The header's "Play all" button, which YouTube sends in place of "More" on some shelves: a
     * watch endpoint with `videoId` + `params` and no `playlistId`. `/next` turns it into a finite
     * queue of the shelf's songs.
     */
    val playAllEndpoint: YouTubeWatchEndpoint? = null,
) {
    /**
     * Where the section's "More" button leads on YouTube Music — a browse page, not a play action.
     * Null when the section ships no such button, which is common: the button is per section.
     *
     * [pageType] is YouTube's own statement of what the target is (`MUSIC_PAGE_TYPE_*`), so routing
     * follows it instead of guessing from the id. `FEmusic_*` pages carry none: they are generic
     * shelf pages.
     */
    data class MoreEndpoint(
        val browseId: String,
        val params: String? = null,
        val pageType: String? = null,
    ) {
        companion object {
            const val PAGE_TYPE_ALBUM = "MUSIC_PAGE_TYPE_ALBUM"
            const val PAGE_TYPE_AUDIOBOOK = "MUSIC_PAGE_TYPE_AUDIOBOOK"
            const val PAGE_TYPE_PLAYLIST = "MUSIC_PAGE_TYPE_PLAYLIST"
            const val PAGE_TYPE_ARTIST = "MUSIC_PAGE_TYPE_ARTIST"
            const val PAGE_TYPE_USER_CHANNEL = "MUSIC_PAGE_TYPE_USER_CHANNEL"
            const val PAGE_TYPE_PODCAST = "MUSIC_PAGE_TYPE_PODCAST_SHOW_DETAIL_PAGE"
        }
    }
}