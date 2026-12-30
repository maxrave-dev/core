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

package com.maxrave.data.mediaservice

import com.maxrave.common.MERGING_DATA_TYPE
import com.maxrave.domain.data.model.browse.album.Track
import com.maxrave.domain.data.model.mediaService.QueueSource
import com.maxrave.domain.data.model.mediaService.QueueSource.QUEUED
import com.maxrave.domain.data.model.mediaService.QueueSource.RECOMMENDED
import com.maxrave.domain.data.model.searchResult.songs.Artist
import com.maxrave.domain.data.player.GenericMediaItem
import com.maxrave.domain.data.player.GenericMediaMetadata
import com.maxrave.domain.mediaservice.handler.QueueData
import com.maxrave.domain.mediaservice.handler.QueueRules
import com.maxrave.domain.mediaservice.player.MediaPlayerInterface
import com.maxrave.domain.mediaservice.player.QueueEdit
import com.maxrave.domain.mediaservice.player.QueueState
import com.maxrave.domain.repository.SongRepository
import com.maxrave.domain.utils.connectArtists
import com.maxrave.domain.utils.toListName
import com.maxrave.ktorext.network.AppNetwork
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.cancellable
import kotlinx.coroutines.flow.lastOrNull
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

private val artworkSize = Regex("=w\\d+-h\\d+")

private const val UNDO_MS = 6_000L

internal class QueueEditor(
    private val player: MediaPlayerInterface,
    private val scope: CoroutineScope,
    private val queueData: MutableStateFlow<QueueData>,
    private val songRepository: SongRepository,
    private val onChanged: () -> Unit,
) {
    /** Above 0 while rows are being appended: the queue is published once per batch, not once per row (#2504). */
    var loading = 0

    /** Above 0 while the queue itself is being loaded, as opposed to a further page. */
    var filling = 0

    private class Removal(
        val rows: List<GenericMediaItem>,
        val playlist: List<GenericMediaItem>,
        val ids: Set<Long>,
    )

    private var removal: Removal? = null
    private var undoJob: Job? = null

    /** Songs the user queued, waiting for the next queue to start. */
    private var carried = emptyList<GenericMediaItem>()
    private var lastItem: GenericMediaItem? = null

    /** The row played before the current one. A queued one stays in the list until a running fade is over. */
    var leftRowId: Long? = null
        private set

    /**
     * Makes [queueData] show the player's own list. It reads the player, never a list handed over by a
     * listener: on Desktop those arrive queued, with snapshots from before other changes.
     */
    fun publish() {
        val rows = player.getCurrentMediaTimeLine()
        if (rows.isEmpty()) return
        // The tracks on screen are still the ones from before the room.
        if (rows.isRoom()) {
            queueData.update { it.copy(data = it.data.copy(playingRowId = null)) }
            return
        }
        val rowId = player.currentMediaItem?.rowId
        queueData.update { state ->
            val previous = state.data.listTracks
            // Desktop can deliver all of a finished batch's timeline notifications at once.
            val tracks = if (previous.size == rows.size && rows.indices.all { previous[it] === rows[it].track }) {
                previous
            } else {
                rows.mapNotNull { it.track }
            }
            if (tracks === previous && rowId == state.data.playingRowId) state
            else state.copy(data = state.data.copy(listTracks = tracks, playingRowId = rowId))
        }
    }

    /** A Listen Together room's queue: its rows have no track. */
    fun isRoom(): Boolean = player.getCurrentMediaTimeLine().isRoom()

    private fun List<GenericMediaItem>.isRoom(): Boolean = any { it.track == null }

    suspend fun add(tracks: List<Track>, next: Boolean, source: QueueSource = QUEUED): Boolean {
        if (tracks.isEmpty()) return false
        val added = tracks.map { track -> itemFor(track, source, keepRowId = false) }
        return awaitEdit { state ->
            val rows = QueueRules.add(state.rows, state.current, added, next, source)
            // With shuffle on the playlist keeps an order of its own, and these belong in it.
            QueueEdit(rows, if (source == QUEUED) null else state.playlist + added)
        }
    }

    suspend fun itemFor(track: Track, source: QueueSource, keepRowId: Boolean = true): GenericMediaItem {
        val thumbnail = track.thumbnails?.lastOrNull()
        val artwork = artworkSize.replace(thumbnail?.url ?: "http://i.ytimg.com/vi/${track.videoId}/maxresdefault.jpg", "=w544-h544")
        val isSong = thumbnail?.height != null && thumbnail.height != 0 && thumbnail.height == thumbnail.width &&
            !artwork.contains("hq720") && !artwork.contains("maxresdefault") && !artwork.contains("sddefault")
        val songInfo = if (track.artists.isNullOrEmpty() && !AppNetwork.current.offlineOnly) {
            songRepository.getSongInfo(track.videoId).cancellable().lastOrNull()
        } else {
            null
        }
        val artist = when {
            songInfo != null -> songInfo.author.orEmpty()
            track.artists.isNullOrEmpty() -> "Various Artists"
            else -> track.artists.toListName().connectArtists()
        }
        val rowTrack = if (track.artists.isNullOrEmpty()) {
            track.copy(artists = listOf(songInfo?.let { Artist(it.authorId, artist) } ?: Artist("", artist)))
        } else {
            track
        }
        val item = GenericMediaItem(
            mediaId = track.videoId,
            uri = track.videoId,
            metadata = GenericMediaMetadata(
                title = track.title,
                artist = artist,
                albumTitle = track.album?.name,
                artworkUri = artwork,
                description = if (isSong) MERGING_DATA_TYPE.SONG else MERGING_DATA_TYPE.VIDEO,
            ),
            customCacheKey = track.videoId,
        )
        return item.asRow(rowTrack, source, if (keepRowId && track.rowId != 0L) track.rowId else item.rowId)
    }

    suspend fun remove(ids: Set<Long>, canUndo: Boolean, all: Boolean = false): Boolean =
        // Repeat all can put the row still playing behind the one a fade is bringing in.
        remove(canUndo) { QueueRules.remove(it.rows, it.current, ids, busy = it.busy, all = all) }

    suspend fun clearQueued(): Boolean = remove(canUndo = true) { QueueRules.clearQueued(it.rows, it.current, it.busy) }

    private suspend fun remove(canUndo: Boolean, rule: (QueueState) -> List<GenericMediaItem>?): Boolean {
        val done = CompletableDeferred<Boolean>()
        var removed: Removal? = null
        player.editQueue({ state ->
            if (state.rows.isRoom()) return@editQueue null
            val rows = rule(state) ?: return@editQueue null
            if (canUndo) {
                val kept = rows.mapTo(HashSet()) { it.rowId }
                val ids = state.rows.mapNotNullTo(HashSet()) { it.rowId.takeUnless(kept::contains) }
                removed = Removal(state.rows, state.playlist, ids)
            }
            QueueEdit(rows)
        }) { edited ->
            if (edited) {
                rememberRemoval(removed)
                changed()
            }
            done.complete(edited)
        }
        return done.await()
    }

    private fun rememberRemoval(removed: Removal?) {
        undoJob?.cancel()
        removal = removed
        queueData.update { it.copy(data = it.data.copy(undoCount = removed?.ids?.size ?: 0)) }
        undoJob = if (removed == null) null else scope.launch {
            delay(UNDO_MS)
            rememberRemoval(null)
        }
    }

    fun undo() {
        edit { state ->
            val removed = removal ?: return@edit null
            rememberRemoval(null)
            QueueEdit(
                QueueRules.putBack(state.rows, state.current, if (state.isShuffled) removed.rows else removed.playlist, removed.ids),
                QueueRules.backInto(state.playlist, removed.playlist, removed.ids),
            )
        }
    }

    suspend fun moveUp(ids: Set<Long>): Boolean = awaitEdit(inRoom = false) { state ->
        QueueRules.moveUp(state.rows, state.current, ids)?.let { QueueEdit(it) }
    }

    suspend fun moveAfter(id: Long, after: Long): Boolean = awaitEdit(inRoom = false) { state ->
        QueueRules.moveAfter(state.rows, state.current, id, after)?.let { QueueEdit(it) }
    }

    fun reshuffle() = edit { QueueRules.reshuffled(it) }

    fun dropRecommended(shouldDrop: () -> Boolean) = edit { state ->
        if (!shouldDrop()) return@edit null
        removal?.let { removed ->
            val remaining = removed.rows.mapNotNullTo(HashSet()) { row ->
                row.rowId.takeIf { it in removed.ids && row.queueSource != RECOMMENDED }
            }
            if (remaining.isEmpty()) {
                rememberRemoval(null)
            } else if (remaining.size != removed.ids.size) {
                removal = Removal(removed.rows, removed.playlist, remaining)
                queueData.update { it.copy(data = it.data.copy(undoCount = remaining.size)) }
            }
        }
        QueueRules.dropRecommended(state.rows, state.busy + state.rows[state.current].rowId)?.let { QueueEdit(it) }
    }

    fun play(rowId: Long) = player.playRow(rowId)

    fun onTransition(item: GenericMediaItem?): Boolean {
        publish()
        val previous = lastItem
        lastItem = item
        if (item == null || previous == null || item.rowId == previous.rowId) return false
        leftRowId = previous.rowId
        return item.mediaId == previous.mediaId
    }

    /** Right before another queue replaces this one: keeps the songs the user queued for it. */
    fun carry() {
        player.editQueue({ state ->
            if (!state.rows.isRoom()) {
                val waiting = state.rows.filter { it.queueSource == QUEUED && it.rowId !in state.busy }
                if (waiting.isNotEmpty()) carried = waiting
            }
            null
        }) {
            lastItem = null
            rememberRemoval(null)
        }
    }

    suspend fun placeCarried() {
        val done = CompletableDeferred<Unit>()
        player.editQueue({ state ->
            if (state.rows.isRoom() || carried.isEmpty()) null else QueueEdit(QueueRules.add(state.rows, state.current, carried, next = false))
        }) { edited ->
            if (edited) {
                carried = emptyList()
                changed()
            }
            done.complete(Unit)
        }
        done.await()
    }

    fun hold(items: List<GenericMediaItem>) {
        carried = items
    }

    /** The player was closed: nothing is carried on, and no late timeline event may leave its rows on screen. */
    fun forget() {
        player.editQueue({ null }) {
            carried = emptyList()
            lastItem = null
            rememberRemoval(null)
            queueData.update { it.copy(data = it.data.copy(listTracks = emptyList(), playingRowId = null)) }
        }
    }

    suspend fun landed(front: Set<Long>) {
        val context = currentCoroutineContext()
        awaitEdit(inRoom = false) { if (context.isActive) QueueRules.landed(it, front) else null }
    }

    private fun changed() {
        publish()
        onChanged()
    }

    private suspend fun awaitEdit(inRoom: Boolean = true, rule: (QueueState) -> QueueEdit?): Boolean {
        val done = CompletableDeferred<Boolean>()
        player.editQueue({ state -> if (!inRoom && state.rows.isRoom()) null else rule(state) }) { edited ->
            if (edited) changed()
            done.complete(edited)
        }
        return done.await()
    }

    private fun edit(rule: (QueueState) -> QueueEdit?) {
        player.editQueue({ state -> if (state.rows.isRoom()) null else rule(state) }) { edited ->
            if (edited) changed()
        }
    }
}
