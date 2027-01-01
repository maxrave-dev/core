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

package com.maxrave.data.audioanalysis

import com.maxrave.common.MERGING_DATA_TYPE
import com.maxrave.data.db.datasource.LocalDataSource
import com.maxrave.data.genre.SongGenreFetcher
import com.maxrave.domain.manager.DataStoreManager
import com.maxrave.ktorext.network.AppNetwork
import com.maxrave.logger.Logger
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.simpmusic.lyrics.SimpMusicLyricsClient
import org.simpmusic.lyrics.models.request.AudioAnalysisBody
import org.simpmusic.lyrics.models.request.GenreBody

/**
 * Shares what the device knows about a song's audio with the SimpMusic Lyrics server, in one request,
 * once the song has been listened to (the scrobble point, see [com.maxrave.data.scrobble.Scrobbler]).
 *
 * By then everything is in place: the format row (YouTube's loudness and length, and Tidal's BPM and key
 * when AutoMix asked for them) is written when the stream is resolved, and the genres are asked for when
 * the song starts. Only what the device has is sent; the server keeps what it holds for anything left out.
 *
 * Rides the "Help build lyrics database" switch, never runs in Downloaded music only, and sends a song at
 * most once per run while a send of it is in flight or among the last [MAX_SENT] that went through.
 */
internal class AudioAnalysisContributor(
    private val localDataSource: LocalDataSource,
    private val genreFetcher: SongGenreFetcher,
    private val simpMusicLyrics: SimpMusicLyricsClient,
    private val dataStoreManager: DataStoreManager,
) {
    private val scope =
        CoroutineScope(
            SupervisorJob() + Dispatchers.IO +
                CoroutineExceptionHandler { _, error -> Logger.w(TAG, "Audio analysis failed: ${error.message}") },
        )

    private val lock = Mutex()
    private val inFlight = HashSet<String>()
    private val sent = LinkedHashSet<String>()

    fun contribute(videoId: String) {
        if (videoId.isBlank()) return
        scope.launch {
            if (dataStoreManager.helpBuildLyricsDatabase.first() != DataStoreManager.TRUE) return@launch
            if (AppNetwork.current.offlineOnly) return@launch
            if (!claim(videoId)) return@launch
            var delivered = false
            try {
                // Genres asked for when the song started may still be on their way.
                genreFetcher.awaitPending(videoId)
                val body = bodyFor(videoId)
                if (body.isEmpty()) return@launch
                simpMusicLyrics
                    .insertAudioAnalysis(body)
                    .onSuccess {
                        delivered = true
                        Logger.d(TAG, "Audio analysis sent for $videoId")
                    }.onFailure { error -> Logger.w(TAG, "Audio analysis not sent: ${error.message}") }
            } finally {
                withContext(NonCancellable) { release(videoId, delivered) }
            }
        }
    }

    private suspend fun bodyFor(videoId: String): AudioAnalysisBody {
        val song = localDataSource.getSong(videoId)
        val audio = localDataSource.getNewFormat(videoId)
        // A stream played as video is stored under this prefix; Android resolves both, so both rows can exist.
        val video = localDataSource.getNewFormat("${MERGING_DATA_TYPE.VIDEO}$videoId")
        // Only labels whose language is known; genres stored before it was kept stay on the device.
        val labelled = song?.genres.orEmpty().filter { it.hl != null }
        val hl = labelled.firstOrNull()?.hl
        val genres =
            labelled
                .filter { it.hl == hl }
                .map { GenreBody(id = it.id, label = it.label) }
                .takeIf { it.isNotEmpty() }
        return AudioAnalysisBody(
            videoId = videoId,
            hl = hl.takeIf { genres != null },
            loudnessDb = (audio?.loudnessDb ?: video?.loudnessDb)?.toDouble(),
            lengthSeconds = audio?.lengthSeconds ?: video?.lengthSeconds ?: song?.durationSeconds?.takeIf { it > 0 },
            // Tidal is only asked on the audio path.
            bpm = audio?.bpm,
            musicKey = audio?.musicKey,
            keyScale = audio?.keyScale,
            genres = genres,
        )
    }

    private suspend fun claim(videoId: String): Boolean =
        lock.withLock {
            if (videoId in inFlight || videoId in sent) {
                false
            } else {
                inFlight += videoId
                true
            }
        }

    private suspend fun release(
        videoId: String,
        delivered: Boolean,
    ) = lock.withLock {
        inFlight -= videoId
        if (delivered) {
            sent += videoId
            if (sent.size > MAX_SENT) sent.remove(sent.first())
        }
    }

    private companion object {
        const val TAG = "AudioAnalysis"
        const val MAX_SENT = 500
    }
}
