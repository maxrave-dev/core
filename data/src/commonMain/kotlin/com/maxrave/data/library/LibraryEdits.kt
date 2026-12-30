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

package com.maxrave.data.library

import com.maxrave.domain.data.entities.LocalPlaylistEntity
import com.maxrave.domain.data.entities.PlaylistEntity
import com.maxrave.domain.data.entities.SongEntity
import com.maxrave.domain.data.model.browse.album.Track
import com.maxrave.domain.repository.LocalPlaylistRepository
import com.maxrave.domain.repository.PlaylistRepository
import com.maxrave.domain.repository.SongRepository
import com.maxrave.domain.utils.LocalResource
import com.maxrave.domain.utils.isLive
import com.maxrave.domain.utils.toSongEntity
import com.maxrave.logger.Logger
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.lastOrNull
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

private const val ROW_TIMEOUT_MS = 5_000L

/** What to say of a change to a playlist, in the language of whoever asked. */
data class PlaylistWords(val done: String, val onYouTube: String, val failed: String)

/** What the repository said about the song at [index] of the batch: its first success is the playlist's own change, a later one YouTube's. */
data class PlaylistEdit(val index: Int, val said: LocalResource<String>)

class LibraryEdits(
    private val songs: SongRepository,
    private val localPlaylists: LocalPlaylistRepository,
    private val playlists: PlaylistRepository,
) {
    class PlaylistNotCreated(override val message: String) : IllegalStateException(message)

    private val scope = CoroutineScope(
        SupervisorJob() + Dispatchers.Main +
            CoroutineExceptionHandler { _, error ->
                Logger.e("LibraryEdits", "Library edit failed (${error::class.simpleName})")
            },
    )

    /** The songs' rows ordered by their first position in [ids]. */
    suspend fun songsOf(ids: List<String>): List<SongEntity> =
        songs.getSongsByListVideoId(ids).firstOrNull().orEmpty().sortedBy { ids.indexOf(it.videoId) }

    /** The song's row, made first when there is none; a row stored before its LIVE chip was seen learns it here. */
    suspend fun stored(track: Track): SongEntity? {
        // toSongEntity takes the last thumbnail of the list, which an empty list does not have.
        val row = track.copy(thumbnails = track.thumbnails?.ifEmpty { null }).toSongEntity()
        val stored = songs.getSongById(row.videoId).firstOrNull()
        if (stored == null || (row.isLive && !stored.isLive)) songs.insertSong(row).firstOrNull()
        return songs.getSongById(row.videoId).firstOrNull()
    }

    /** Returns the rows that needed a change; waits for the first row's update, not its download. */
    suspend fun like(ids: List<String>, liked: Boolean): List<SongEntity> {
        val changed = songsOf(ids).filterNot { it.liked == liked }
        val first = changed.firstOrNull() ?: return changed
        scope.launch { changed.forEach { songs.updateLikeStatus(it.videoId, if (liked) 1 else 0) } }
        withTimeoutOrNull(ROW_TIMEOUT_MS) { songs.getSongAsFlow(first.videoId).first { it != null && it.liked == liked } }
        return changed
    }

    /** The heart of a playlist's own page, for a card whose page was never opened. */
    suspend fun likePlaylist(playlist: PlaylistEntity, liked: Boolean) {
        playlists.insertPlaylist(playlist)
        playlists.updatePlaylistLiked(playlist.id, if (liked) 1 else 0)
    }

    /** Returns the id of the new playlist. */
    suspend fun createPlaylist(title: String, message: String): Long {
        val result = localPlaylists.insertLocalPlaylist(LocalPlaylistEntity(title = title), message).lastOrNull()
        if (result !is LocalResource.Success) {
            throw PlaylistNotCreated(result?.message ?: "The playlist was not created")
        }
        // The repository does not say which row it made: ids only grow, so the newest of that name is it.
        return localPlaylists.getAllLocalPlaylists().first().filter { it.title == title }.maxOf { it.id }
    }

    /** The rows of [ids] that are not in the playlist yet. */
    suspend fun newTo(playlistId: Long, ids: List<String>): List<SongEntity> {
        val playlist = localPlaylists.getAllLocalPlaylists().first().find { it.id == playlistId }
        val already = playlist?.tracks.orEmpty()
        return songsOf(ids).filterNot { it.videoId in already }
    }

    /** [before] runs before each song, and ends the rest by throwing. */
    fun add(playlistId: Long, picked: List<SongEntity>, words: PlaylistWords, before: suspend () -> Unit = {}): Flow<PlaylistEdit> = flow {
        picked.forEachIndexed { index, song ->
            before()
            localPlaylists.addTrackToLocalPlaylist(playlistId, song, words.done, words.onYouTube, words.failed)
                .collect { emit(PlaylistEdit(index, it)) }
        }
    }

    /** Null when none of the songs could be found, before any playlist change begins. */
    suspend fun remove(
        playlistId: Long,
        rows: List<Pair<Int, String>>,
        words: PlaylistWords,
        before: suspend () -> Unit = {},
    ): Flow<PlaylistEdit>? {
        val stored = songs.getSongsByListVideoId(rows.map { it.second }.distinct()).first().associateBy { it.videoId }
        if (stored.isEmpty()) return null
        return flow {
            rows.forEachIndexed { index, (row, videoId) ->
                val song = stored[videoId] ?: return@forEachIndexed
                before()
                localPlaylists.removeTrackFromLocalPlaylist(playlistId, song, row, words.done, words.onYouTube, words.failed)
                    .collect { emit(PlaylistEdit(index, it)) }
            }
        }
    }

    /** Keeps the repository's failure when the rows are no longer there. Linked playlists move on YouTube too. */
    suspend fun move(playlistId: Long, from: Int, to: Int, synced: Boolean): LocalResource<String>? =
        if (synced) {
            localPlaylists.moveItemInSyncedPlaylist(playlistId, from, to).lastOrNull()
        } else {
            localPlaylists.moveItemInLocalPlaylist(playlistId, from, to).lastOrNull()
        }

    fun rename(playlistId: Long, title: String, words: PlaylistWords): Flow<LocalResource<String>> =
        localPlaylists.updateTitleLocalPlaylist(playlistId, title, words.done, words.onYouTube, words.failed)
}
