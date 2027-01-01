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

package com.maxrave.domain.data.model.blocked

import com.maxrave.domain.data.model.browse.album.Track
import com.maxrave.domain.data.model.home.Content
import com.maxrave.domain.data.model.home.HomeItem
import com.maxrave.domain.data.model.searchResult.songs.Artist

/** A song the user blocked, with what its row in the Blocked list shows. */
data class BlockedSong(
    val videoId: String,
    val title: String,
    val artists: String = "",
    val thumbnail: String? = null,
)

/** An artist the user blocked. [id] is null for a credit YouTube sent as a name alone. */
data class BlockedArtist(
    val id: String?,
    val name: String,
    val thumbnail: String? = null,
)

/**
 * The songs and artists the user blocked, newest first. They stay out of radios, the radio Endless
 * queue goes on with, and Home; playlists, albums, search and artist pages still show and play them.
 */
data class BlockedContent(
    val songs: List<BlockedSong> = emptyList(),
    val artists: List<BlockedArtist> = emptyList(),
) {
    private val songIds = songs.mapTo(HashSet()) { it.videoId }
    private val artistIds = artists.mapNotNullTo(HashSet()) { it.id }
    private val artistNames = artists.mapTo(HashSet()) { it.name.nameKey() }

    /** Blocked artists that have no id of their own, the only ones a credit WITH an id is compared to by name. */
    private val namesWithoutId = artists.filter { it.id == null }.mapTo(HashSet()) { it.name.nameKey() }

    val isEmpty: Boolean get() = songs.isEmpty() && artists.isEmpty()

    fun blocksSong(videoId: String?): Boolean = videoId != null && videoId in songIds

    /**
     * By channel id. Names are compared only where one side has no id: two artists can share a name,
     * so a name never overrules two different ids.
     */
    fun blocksArtist(
        id: String?,
        name: String,
    ): Boolean =
        if (id.isNullOrBlank()) {
            name.nameKey() in artistNames
        } else {
            id in artistIds || name.nameKey() in namesWithoutId
        }

    fun blocks(
        videoId: String?,
        artists: List<Artist>?,
    ): Boolean = blocksSong(videoId) || artists.orEmpty().any { blocksArtist(it.id, it.name) }

    fun blocks(track: Track): Boolean = blocks(track.videoId, track.artists)
}

private fun String.nameKey() = trim().lowercase()

/** Home without the blocked songs, their albums and artists; a shelf left empty, or made for a blocked artist, goes too. */
fun List<HomeItem>.withoutBlocked(blocked: BlockedContent): List<HomeItem> {
    if (blocked.isEmpty) return this
    return mapNotNull { item ->
        if (item.channelId?.let { blocked.blocksArtist(it, item.title) } == true) return@mapNotNull null
        val contents = item.contents.filterNot { it != null && blocked.blocksCard(it) }
        when {
            contents.size == item.contents.size -> item
            contents.isEmpty() -> null
            else -> item.copy(contents = contents)
        }
    }
}

/** An artist's own card carries the channel as its `browseId`; every other card credits its artists. */
fun BlockedContent.blocksCard(content: Content): Boolean =
    blocks(content.videoId, content.artists) || content.browseId?.let { blocksArtist(it, content.title) } == true
