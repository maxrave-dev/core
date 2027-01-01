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

import com.maxrave.domain.data.model.searchResult.songs.Artist
import com.maxrave.domain.data.model.searchResult.songs.Thumbnail
import com.maxrave.domain.data.model.streams.YouTubeWatchEndpoint

/** The most Speed dial holds: three pages of nine on a phone, as on YouTube Music. */
const val SPEED_DIAL_SIZE = 27

enum class SpeedDialKind {
    SONG,
    ALBUM,
    PLAYLIST,
    ARTIST,
    PODCAST,

    /** A playlist made in this app, whose [SpeedDialPin.id] is its number in the database. */
    LOCAL_PLAYLIST,
}

/** What can stand in Speed dial and be pinned to it. */
data class SpeedDialPin(
    val kind: SpeedDialKind,
    val id: String,
    val title: String,
    /** Who it is by: a playlist's author has no id. */
    val artists: List<Artist> = emptyList(),
    val thumbnail: String? = null,
    /** What an album's play button plays. */
    val playlistId: String? = null,
) {
    /** The same for the same thing: a playlist's page adds a VL to its id, and a Home card does not. */
    val key: String
        get() = if (kind == SpeedDialKind.LOCAL_PLAYLIST) "${kind.name}:$id" else id.removePrefix("VL")
}

/** One tile. [content] is what it opens and plays, the same as a Home card's. */
data class SpeedDialItem(
    val pin: SpeedDialPin,
    val content: Content,
    val pinned: Boolean,
)

/** YouTube's "Listen again" shelf, told by where its More button leads: its title is in the user's language. */
val HomeItem.isListenAgain: Boolean
    get() = moreEndpoint?.browseId?.isListenAgainPage() == true

/** Whether this is the id of the page behind Listen again's More button. */
fun String.isListenAgainPage(): Boolean = endsWith("listen_again")

/**
 * What Speed dial holds: the [pins] in the order they were pinned, then what YouTube lists under Listen
 * again among [shelves], then what was [heard] often on this device, each thing once.
 */
fun speedDial(
    shelves: List<HomeItem>,
    pins: List<SpeedDialPin>,
    heard: List<SpeedDialPin>,
): List<SpeedDialItem> {
    val listed =
        shelves
            .filter { it.isListenAgain }
            .flatMap { it.contents }
            .mapNotNull { card -> card?.toSpeedDialPin()?.let { SpeedDialItem(it, card, pinned = false) } }
    return (
        pins.map { SpeedDialItem(it, it.toContent(), pinned = true) } +
            listed +
            heard.map { SpeedDialItem(it, it.toContent(), pinned = false) }
    ).distinctBy { it.pin.key }.take(SPEED_DIAL_SIZE)
}

/** Null for a card that leads nowhere. */
fun Content.toSpeedDialPin(): SpeedDialPin? {
    val song = videoId?.takeIf { it.isNotEmpty() }
    val page = playlistId ?: browseId
    val kind =
        when {
            song != null -> SpeedDialKind.SONG
            page == null -> return null
            page.startsWith("UC") -> SpeedDialKind.ARTIST
            playlistId != null -> SpeedDialKind.PLAYLIST
            page.startsWith("MPSP") -> SpeedDialKind.PODCAST
            else -> SpeedDialKind.ALBUM
        }
    return SpeedDialPin(
        kind = kind,
        id = song ?: page.orEmpty(),
        title = title,
        artists =
            when (kind) {
                SpeedDialKind.SONG, SpeedDialKind.ALBUM -> artists.orEmpty()
                SpeedDialKind.ARTIST -> emptyList()
                // On these cards `artists` holds the view count. The line under the title is every run
                // YouTube sent, joined, and who it is by comes first.
                else -> listOfNotNull(description?.substringBefore(" • ")?.trim()?.takeIf { it.isNotEmpty() }?.let { Artist(null, it) })
            },
        thumbnail = thumbnails.lastOrNull()?.url,
        playlistId = playEndpoint?.playlistId.takeIf { kind == SpeedDialKind.ALBUM },
    )
}

private val coverSize = Regex("=w\\d+-h\\d+")

/** The card it opens and plays as. A playlist of this app has no ids here: its page is opened by its number. */
fun SpeedDialPin.toContent(): Content =
    Content(
        album = null,
        artists = artists,
        description = artists.joinToString { it.name },
        isExplicit = null,
        playlistId = id.takeIf { kind == SpeedDialKind.PLAYLIST },
        browseId = id.takeIf { kind == SpeedDialKind.ALBUM || kind == SpeedDialKind.ARTIST || kind == SpeedDialKind.PODCAST },
        // Whether a song plays as a video is read off the shape of its picture, which only YouTube's own stills have wide.
        thumbnails =
            listOfNotNull(
                when {
                    thumbnail == null -> null
                    "ytimg.com" in thumbnail -> Thumbnail(720, thumbnail, 1280)
                    // A song pinned from a list came with a cover the size of a list's.
                    kind == SpeedDialKind.SONG -> Thumbnail(544, coverSize.replace(thumbnail, "=w544-h544"), 544)
                    else -> Thumbnail(544, thumbnail, 544)
                },
            ),
        title = title,
        videoId = id.takeIf { kind == SpeedDialKind.SONG },
        views = null,
        playEndpoint = playlistId?.let { YouTubeWatchEndpoint(playlistId = it) },
    )
