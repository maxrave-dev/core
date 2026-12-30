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

import com.maxrave.common.Config
import com.maxrave.common.LOCAL_PLAYLIST_ID
import com.maxrave.domain.data.model.browse.album.Track
import com.maxrave.domain.data.model.streams.YouTubeWatchEndpoint
import com.maxrave.domain.mediaservice.handler.MediaPlayerHandler
import com.maxrave.domain.mediaservice.handler.PlaylistType
import com.maxrave.domain.mediaservice.handler.QueueData
import com.maxrave.domain.repository.LocalPlaylistRepository
import com.maxrave.domain.repository.PlaylistRepository
import com.maxrave.domain.repository.SongRepository
import com.maxrave.domain.utils.Resource
import com.maxrave.domain.utils.isRadioQueueId
import com.maxrave.domain.utils.toTrack
import com.maxrave.ktorext.network.AppNetwork
import com.maxrave.logger.Logger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.flow.getAndUpdate
import kotlinx.coroutines.flow.updateAndGet
import kotlinx.coroutines.launch

private const val TAG = "QueueStarter"

data class ListStart(
    val tracks: List<Track>,
    val index: Int,
    val playlistId: String?,
    val name: String?,
    val type: Kind,
    val continuation: String?,
    val shuffle: Boolean = false,
) {
    enum class Kind { PLAYLIST, ALBUM, LOCAL_PLAYLIST, RADIO }
}

/** Starts something to play, for whoever asks: the last start wins, and ends what an earlier one still loads. */
class QueueStarter(
    private val handler: MediaPlayerHandler,
    private val songs: SongRepository,
    private val playlists: PlaylistRepository,
    private val localPlaylists: LocalPlaylistRepository,
) {
    private val scope = CoroutineScope(
        SupervisorJob() + Dispatchers.Main +
            CoroutineExceptionHandler { _, error ->
                Logger.e(TAG, "Player task failed (${error::class.simpleName})")
            },
    )

    private val current = MutableStateFlow<Job?>(null)
    private val begun = MutableStateFlow(0)

    /**
     * Runs [load] in the place of the one before. [onFailure] gets what went wrong, in words for the user, and [numbered]
     * what [count] is with this one, before it begins.
     */
    fun start(onFailure: (String) -> Unit = {}, numbered: (Int) -> Unit = {}, load: suspend QueueStarter.() -> Unit): Job {
        val job = scope.launch(start = CoroutineStart.LAZY) {
            try {
                load()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                currentCoroutineContext().ensureActive()
                Logger.e(TAG, "Play command failed (${error::class.simpleName})")
                onFailure(error.message ?: "Could not play track")
            }
        }
        numbered(begun.updateAndGet { it + 1 })
        current.getAndUpdate { job }?.cancel()
        // Does nothing when another start has already taken this one's place.
        job.start()
        return job
    }

    /** Another number each time something is put on, to tell later whether anything was since then. */
    val count get() = begun.value

    /** What was put on last is not to come any more. Counts as something put on, and answers with what [count] is with it. */
    fun cancel(): Int {
        val number = begun.updateAndGet { it + 1 }
        current.getAndUpdate { null }?.cancel()
        return number
    }

    /** [begins] is given the first song when everything is looked up, right before the queue there was goes. */
    suspend fun radio(track: Track, name: String? = null, begins: suspend (Track) -> Unit = {}) {
        replaceQueue(
            QueueData.Data(
                listTracks = listOf(track),
                playlistId = "RDAMVM${track.videoId}",
                playlistName = name ?: "\"${track.title}\" Radio",
                playlistType = PlaylistType.RADIO,
            ),
            track,
            begins,
        )
        handler.loadMediaItem(track, Config.SONG_CLICK, index = null)
    }

    suspend fun list(request: ListStart, begins: suspend (Track) -> Unit = {}) {
        val id = request.playlistId
        val localId = id?.takeIf { it.startsWith(LOCAL_PLAYLIST_ID) }?.removePrefix(LOCAL_PLAYLIST_ID)?.toLongOrNull()
        if (request.shuffle && request.type == ListStart.Kind.LOCAL_PLAYLIST && localId != null) {
            val row = localPlaylists.getPlaylistRows(localId).randomOrNull()
                ?: throw IllegalStateException("Playlist is empty")
            val track = songs.getSongById(row.songId).firstOrNull()?.toTrack()
                ?: throw IllegalStateException("Track not found")
            val queue = QueueData.Data(
                listTracks = listOf(track),
                playlistId = id,
                playlistName = request.name,
                playlistType = PlaylistType.LOCAL_PLAYLIST,
                continuation = "",
            )
            replaceQueue(queue, track, begins)
            handler.shufflePlaylist(row.id)
            return
        }

        val album = request.type == ListStart.Kind.ALBUM
        val remoteId = id?.removePrefix("VL")
        if (request.shuffle && (request.type == ListStart.Kind.PLAYLIST || request.type == ListStart.Kind.RADIO) &&
            !remoteId.isNullOrBlank() && !AppNetwork.current.offlineOnly
        ) {
            val endpoint = playlists.getPlaylistData(remoteId, "%1\$s views").firstOrNull()?.data?.first?.shuffleEndpoint
                ?: YouTubeWatchEndpoint(
                    playlistId = remoteId,
                    params = if (remoteId.startsWith("RD")) "wAEB8gECGAE%3D" else "wAEB8gECKAE%3D",
                )
            val result = songs.getRadioFromEndpoint(endpoint).firstOrNull()
            val data = result?.data
            if (result is Resource.Success && data != null && data.first.isNotEmpty()) {
                startQueue(data.first, 0, endpoint.playlistId, request.name, PlaylistType.RADIO, data.second, Config.RADIO_CLICK, begins)
                return
            }
        }

        val tracks = if (request.shuffle) request.tracks.shuffled() else request.tracks
        val index = when {
            !request.shuffle -> request.index
            album -> tracks.indices.random()
            else -> 0
        }
        val type = when (request.type) {
            ListStart.Kind.ALBUM -> if (request.shuffle) PlaylistType.PLAYLIST else PlaylistType.ALBUM
            ListStart.Kind.LOCAL_PLAYLIST -> PlaylistType.LOCAL_PLAYLIST
            ListStart.Kind.RADIO -> if (request.shuffle) PlaylistType.PLAYLIST else PlaylistType.RADIO
            ListStart.Kind.PLAYLIST -> PlaylistType.PLAYLIST
        }
        startQueue(
            tracks, index, if (album) remoteId else id, request.name, type,
            request.continuation.takeUnless { request.shuffle },
            when {
                album -> Config.ALBUM_CLICK
                type == PlaylistType.RADIO -> Config.RADIO_CLICK
                else -> Config.PLAYLIST_CLICK
            },
            begins,
        )
    }

    suspend fun endpoint(endpoint: YouTubeWatchEndpoint, name: String?, begins: suspend (Track) -> Unit = {}) {
        val result = songs.getRadioFromEndpoint(endpoint).firstOrNull()
        currentCoroutineContext().ensureActive()
        val data = result?.data
        if (result !is Resource.Success || data == null || data.first.isEmpty()) {
            throw IllegalStateException(result?.message ?: "No tracks found")
        }

        val isRadio = endpoint.playlistId?.isRadioQueueId() == true
        startQueue(
            data.first, 0, endpoint.playlistId, name,
            if (isRadio) PlaylistType.RADIO else PlaylistType.PLAYLIST,
            data.second, if (isRadio) Config.RADIO_CLICK else Config.PLAYLIST_CLICK, begins,
        )
    }

    private suspend fun startQueue(
        tracks: List<Track>,
        index: Int,
        playlistId: String?,
        name: String?,
        type: PlaylistType,
        continuation: String?,
        click: String,
        begins: suspend (Track) -> Unit,
    ) {
        val track = tracks[index]
        val queue = QueueData.Data(
            listTracks = tracks,
            playlistId = playlistId,
            playlistName = name,
            playlistType = type,
            continuation = continuation,
        )
        replaceQueue(queue, track, begins)
        handler.loadMediaItem(track, click, index)
    }

    private suspend fun replaceQueue(queue: QueueData.Data, first: Track, begins: suspend (Track) -> Unit) {
        begins(first)
        currentCoroutineContext().ensureActive()
        Logger.i("Play", "${queue.listTracks.size} songs of ${queue.playlistId} from ${first.videoId}")
        handler.reset()
        handler.setQueueData(queue.copy(firstPlayedTrack = first))
    }
}
