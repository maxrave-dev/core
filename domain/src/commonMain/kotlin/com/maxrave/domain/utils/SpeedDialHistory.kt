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
package com.maxrave.domain.utils

import com.maxrave.domain.data.model.blocked.BlockedContent
import com.maxrave.domain.data.model.blocked.blocksCard
import com.maxrave.domain.data.model.home.SPEED_DIAL_SIZE
import com.maxrave.domain.data.model.home.SpeedDialKind
import com.maxrave.domain.data.model.home.SpeedDialPin
import com.maxrave.domain.data.model.home.toContent
import com.maxrave.domain.data.model.searchResult.songs.Artist
import com.maxrave.domain.extension.now
import com.maxrave.domain.manager.DataStoreManager
import com.maxrave.domain.repository.AlbumRepository
import com.maxrave.domain.repository.AnalyticsRepository
import com.maxrave.domain.repository.ArtistRepository
import com.maxrave.domain.repository.SongRepository
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.atTime
import kotlinx.datetime.minus

private const val HEARD_DAYS = 30

/**
 * What fills Speed dial for someone not signed in, whom YouTube sends no Listen again: the songs, artists
 * and albums played most on this device in the last [HEARD_DAYS] days. Empty while signed in, and with
 * local tracking off.
 */
suspend fun loadSpeedDialHistory(
    dataStore: DataStoreManager,
    analytics: AnalyticsRepository,
    songs: SongRepository,
    artists: ArtistRepository,
    albums: AlbumRepository,
): List<SpeedDialPin> {
    if (dataStore.loggedIn.first() == DataStoreManager.TRUE) return emptyList()
    if (dataStore.localTrackingEnabled.first() != DataStoreManager.TRUE) return emptyList()
    val end = now()
    val start = end.date.minus(HEARD_DAYS, DateTimeUnit.DAY).atTime(0, 0)
    val songIds = analytics.queryTopPlayedSongsInRange(start, end).first().map { it.videoId }.take(SPEED_DIAL_SIZE)
    val artistIds = analytics.queryTopArtistsInRange(start, end).first().map { it.channelId }.filter { it.isNotBlank() }
    val albumIds = analytics.queryTopAlbumsInRange(start, end).first().map { it.albumBrowseId }.filter { it.isNotBlank() }
    return takeTurns(
        songs =
            if (songIds.isEmpty()) {
                emptyList()
            } else {
                songs.getSongsByListVideoId(songIds).first().map { song ->
                    SpeedDialPin(
                        kind = SpeedDialKind.SONG,
                        id = song.videoId,
                        title = song.title,
                        artists = song.artistName.orEmpty().mapIndexed { at, name -> Artist(song.artistId?.getOrNull(at), name) },
                        thumbnail = song.thumbnails,
                    )
                }
            },
        artists =
            artistIds.take(SPEED_DIAL_SIZE / 3).mapNotNull { artists.getArtistById(it).firstOrNull() }.map { artist ->
                SpeedDialPin(SpeedDialKind.ARTIST, artist.channelId, artist.name, thumbnail = artist.thumbnails)
            },
        albums =
            albumIds.take(SPEED_DIAL_SIZE / 3).mapNotNull { albums.getAlbum(it).firstOrNull() }.map { album ->
                SpeedDialPin(
                    kind = SpeedDialKind.ALBUM,
                    id = album.browseId,
                    title = album.title,
                    artists = album.artistName.orEmpty().mapIndexed { at, name -> Artist(album.artistId?.getOrNull(at), name) },
                    thumbnail = album.thumbnails,
                    playlistId = album.audioPlaylistId.takeIf { it.isNotBlank() },
                )
            },
    )
}

/** Song, artist, song, album and over again, so that one kind does not fill the first page by itself. */
internal fun takeTurns(
    songs: List<SpeedDialPin>,
    artists: List<SpeedDialPin>,
    albums: List<SpeedDialPin>,
): List<SpeedDialPin> {
    val song = songs.iterator()
    val turns = listOf(song, artists.iterator(), song, albums.iterator())
    return buildList {
        while (size < SPEED_DIAL_SIZE && turns.any { it.hasNext() }) {
            turns.forEach { if (it.hasNext()) add(it.next()) }
        }
    }.take(SPEED_DIAL_SIZE)
}

/** Home's shelves lose what is blocked where they are read; this is for what was heard here. */
fun List<SpeedDialPin>.withoutBlocked(blocked: BlockedContent): List<SpeedDialPin> =
    if (blocked.isEmpty) this else filterNot { blocked.blocksCard(it.toContent()) }
