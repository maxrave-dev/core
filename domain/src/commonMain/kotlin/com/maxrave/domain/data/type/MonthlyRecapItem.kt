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

package com.maxrave.domain.data.type

/**
 * One month's recap, as the Library grid sees it.
 *
 * A [PlaylistType] because the Wrapped tab draws its recaps through the same `GridLibraryPlaylist`
 * every other playlist list in Library uses, and that component renders only what implements this
 * marker — a parallel row model would mean a second, divergent way of drawing a playlist tile.
 *
 * [year] and [month] are the identity; everything the tile prints is resolved before it gets here.
 * [title] is a resolved string rather than a `StringResource`, because "Recap January" is a format
 * string plus a month name and a resource reference cannot carry the argument.
 *
 * It carries NO artwork on purpose. A recap is a playlist, so it gets the tile every artwork-less
 * playlist in this app gets: the deterministic gradient with its own name written on it, drawn by
 * `painterPlaylistThumbnail`, exactly as a local playlist does. It briefly borrowed the month's
 * top song's cover instead, which made the tile read as that song rather than as a recap.
 *
 * [month] is 1..12, matching `kotlinx.datetime.Month.number`, so it round-trips into the
 * navigation argument without an enum lookup.
 */
data class MonthlyRecapItem(
    val year: Int,
    val month: Int,
    val title: String,
) : PlaylistType {
    /**
     * Assembled on this device out of this device's own listening history — nothing about it comes
     * from YouTube, and it is not an album, a radio or a podcast. [PlaylistType.Type.LOCAL] is the
     * only honest answer left, and it is also the one that makes the full-width row (the one place
     * this is read) print "Playlist".
     */
    override fun playlistType(): PlaylistType.Type = PlaylistType.Type.LOCAL
}
