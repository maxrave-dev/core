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

package com.maxrave.data.radio

import com.maxrave.domain.data.model.blocked.BlockedContent
import com.maxrave.domain.data.model.browse.album.Track
import com.maxrave.domain.data.model.searchResult.songs.Artist
import com.maxrave.kotlinytmusicscraper.models.SongItem

/**
 * A radio page without what the user blocked. A page that would be left with nothing is kept as it
 * came, as [AiArtistFilter.skipAiArtists] does: that is the radio of a blocked artist, opened on purpose.
 */
internal fun List<SongItem>.withoutBlocked(blocked: BlockedContent): List<SongItem> =
    keepUnless(blocked) { song -> blocked.blocks(song.id, song.artists.map { Artist(id = it.id, name = it.name) }) }

/** [withoutBlocked] for a radio opened as a playlist page, which arrives as tracks. */
internal fun List<Track>.withoutBlockedTracks(blocked: BlockedContent): List<Track> = keepUnless(blocked) { blocked.blocks(it) }

private inline fun <T> List<T>.keepUnless(
    blocked: BlockedContent,
    drop: (T) -> Boolean,
): List<T> = if (blocked.isEmpty) this else filterNot(drop).ifEmpty { this }
