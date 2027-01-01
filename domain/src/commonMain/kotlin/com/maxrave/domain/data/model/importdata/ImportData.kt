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

package com.maxrave.domain.data.model.importdata

import kotlinx.serialization.Serializable

/**
 * The file the SimpMusic web converter produces from a Spotify export or another client's backup.
 *
 * The web side has already matched every track to a YouTube Music videoId, so nothing here is
 * looked up again — the app only parses this and writes rows. The converter caps a file at 10,000
 * songs and 500 playlists, which is what lets the whole thing be decoded in one pass.
 *
 * See docs/import-format-v1.md for the field-by-field contract.
 */
@Serializable
data class ImportData(
    val songs: List<ImportSong> = emptyList(),
    val playlists: List<ImportPlaylist> = emptyList(),
)

/**
 * One track. [videoId] is unique across the whole file — playlists reference songs by id only.
 *
 * [artistId] is positionally aligned with [artistName]. A shorter-but-non-null [artistId] would be
 * read past its end when a stored song is turned back into a track, so the importer drops the id
 * list entirely whenever the two sizes disagree.
 */
@Serializable
data class ImportSong(
    val videoId: String,
    val title: String,
    val artistName: List<String>? = null,
    val artistId: List<String>? = null,
    val albumName: String? = null,
    val albumId: String? = null,
    val duration: String = "",
    val durationSeconds: Int = 0,
    val isExplicit: Boolean = false,
    val thumbnails: String? = null,
    val videoType: String = "",
)

/**
 * One playlist, created locally and never synced to YouTube.
 *
 * [videoIds] carries the track order. An id with no matching entry in [ImportData.songs] is skipped
 * rather than written, because `pair_song_local_playlist` has a foreign key to `song.videoId`.
 */
@Serializable
data class ImportPlaylist(
    val title: String,
    val thumbnail: String? = null,
    val videoIds: List<String> = emptyList(),
)

/**
 * The file the SimpMusic web converter writes from a Spotify or Apple Music playlist or album link
 * (`/tools/playlist-converter/link`).
 *
 * Unlike [ImportData] nothing here is matched yet: a song carries its source's own track id
 * ([LinkImportSong.key]), so the app finds each one on YouTube Music before anything is written.
 * Spotify and Apple Music files have the same shape and are read the same way. One file holds one
 * playlist of up to 10,000 tracks.
 */
@Serializable
data class LinkImportData(
    val songs: List<LinkImportSong> = emptyList(),
    val playlists: List<LinkImportPlaylist> = emptyList(),
)

/**
 * One source track. [key] is unique across the file and is only how playlists name their songs; it
 * is never sent anywhere.
 *
 * [artistName] holds one entry per artist for Spotify playlists, but one entry with the whole credit
 * ("KAROL G, Judeline & rusowsky") for Spotify albums and Apple Music. [durationSeconds] is 0 when
 * the source gave none.
 */
@Serializable
data class LinkImportSong(
    val key: String,
    val title: String,
    val artistName: List<String>? = null,
    val albumName: String? = null,
    val durationSeconds: Int = 0,
    val isExplicit: Boolean = false,
    val thumbnails: String? = null,
)

/** One playlist or album. [keys] carries the track order and may repeat a key. */
@Serializable
data class LinkImportPlaylist(
    val title: String,
    val thumbnail: String? = null,
    val keys: List<String> = emptyList(),
)

/**
 * What an import actually wrote, reported to the user when it finishes.
 *
 * [skippedEntries] counts playlist entries whose videoId had no song in the file — a converter bug
 * rather than a user error, but worth surfacing so a half-empty playlist is not a mystery.
 *
 * [notFound] counts songs of a link file that could not be found on YouTube Music; they are left out
 * of the library and of the playlist. Always 0 for a file that already carries videoIds.
 */
data class ImportResult(
    val playlistsCreated: Int,
    val songsImported: Int,
    val skippedEntries: Int,
    val notFound: Int = 0,
)
