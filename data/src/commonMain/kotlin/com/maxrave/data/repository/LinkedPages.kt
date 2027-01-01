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

import com.maxrave.domain.data.model.browse.LinkedPage
import com.maxrave.domain.utils.isRadioPlaylistId

/** How the list of an album's songs begins, which is what its share link names. */
private const val ALBUM_LIST = "OLAK5uy_"

/** What a podcast's page has before the id of its list. */
internal const val PODCAST_PAGE = "MPSP"

private const val ALBUM_PAGE = "MPRE"

/**
 * The page the list [listId] of a link belongs to. [pageOf] tells the page YouTube opens for a list, null without an
 * answer; [albumsOf] tells the albums named by the songs of a list.
 */
internal suspend fun linkedPage(
    listId: String,
    pageOf: suspend (listId: String) -> String?,
    albumsOf: suspend (listId: String) -> Set<String>,
): LinkedPage {
    val id = listId.removePrefix("VL")
    val playlist = LinkedPage(LinkedPage.Kind.PLAYLIST, "VL$id")
    // What 2.9.0 and older shared of a podcast.
    if (id.startsWith(PODCAST_PAGE)) return LinkedPage(LinkedPage.Kind.PODCAST, id)
    // The playlist page knows a radio by its id, and only without the VL.
    if (id.isRadioPlaylistId()) return LinkedPage(LinkedPage.Kind.PLAYLIST, id)
    if (!id.startsWith(ALBUM_LIST) && !id.startsWith("PL")) return playlist
    val page = pageOf(id) ?: return playlist
    return when {
        page.startsWith(ALBUM_PAGE) -> LinkedPage(LinkedPage.Kind.ALBUM, page)
        page.startsWith(PODCAST_PAGE) -> LinkedPage(LinkedPage.Kind.PODCAST, page)
        // YouTube calls a few singles a playlist, whose page then has no title and cannot open. Their songs name the
        // one album still. The songs of a chart name none, and an artist's top songs many: those are playlists.
        id.startsWith(ALBUM_LIST) && page.startsWith("VL") -> albumsOf(id).singleOrNull()?.let { LinkedPage(LinkedPage.Kind.ALBUM, it) } ?: playlist
        else -> playlist
    }
}
