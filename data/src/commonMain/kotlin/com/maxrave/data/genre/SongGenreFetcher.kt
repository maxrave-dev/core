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

package com.maxrave.data.genre

import com.maxrave.data.db.datasource.LocalDataSource
import com.maxrave.domain.data.model.genre.SongGenre
import com.maxrave.domain.manager.DataStoreManager
import com.maxrave.kotlinytmusicscraper.YouTube
import com.maxrave.ktorext.network.AppNetwork
import com.maxrave.logger.Logger
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.getAndUpdate
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.time.Duration.Companion.seconds

/**
 * The one place that asks YouTube for a song's genres and stores them on its `song` row.
 *
 * Genres are the chips YouTube puts above the song's radio (`RDATG…E`). A failed request writes
 * nothing, so the row stays null and the next start of the song asks again; an answer with no chip
 * is stored as an empty list and never asked again.
 */
internal class SongGenreFetcher(
    private val localDataSource: LocalDataSource,
    private val youTube: YouTube,
    private val dataStoreManager: DataStoreManager,
) {
    private val scope =
        CoroutineScope(
            SupervisorJob() + Dispatchers.IO +
                CoroutineExceptionHandler { _, error -> Logger.w(TAG, "Genre lookup failed: ${error.message}") },
        )

    /** Songs being looked up right now, so one song never has two requests at once. */
    private val inFlight = MutableStateFlow<Set<String>>(emptySet())

    /**
     * From the player handlers when a track starts: only while local tracking is on, only when the
     * row's [stored] genres are null, never in Downloaded music only.
     */
    fun requestFromPlayback(
        videoId: String,
        stored: List<SongGenre>?,
    ) {
        if (stored != null || videoId.isBlank() || AppNetwork.current.offlineOnly) return
        scope.launch {
            if (dataStoreManager.localTrackingEnabled.first() != DataStoreManager.TRUE) return@launch
            lookUp(videoId)
        }
    }

    /**
     * The stored genres, or one request now when the row has none. Null when there is no row, the
     * request failed, or Downloaded music only is on. A second caller for a song already being looked
     * up waits for that request instead of sending another.
     */
    suspend fun lookUp(videoId: String): List<SongGenre>? =
        withContext(Dispatchers.IO) {
            val row = localDataSource.getSong(videoId) ?: return@withContext null
            row.genres?.let { return@withContext it }
            if (AppNetwork.current.offlineOnly) return@withContext null
            val claimed = videoId !in inFlight.getAndUpdate { it + videoId }
            if (!claimed) {
                inFlight.first { videoId !in it }
                return@withContext localDataSource.getSong(videoId)?.genres
            }
            try {
                // The labels come back in the request's language; it is stored with them.
                val hl = youTube.locale.hl
                val chips =
                    youTube.songGenres(videoId).getOrElse { error ->
                        Logger.w(TAG, "Genres for $videoId failed: ${error.message}")
                        return@withContext null
                    }
                val genres =
                    chips
                        .mapNotNull { chip ->
                            chip.token
                                .removePrefix(RADIO_PREFIX)
                                .takeIf { it.isNotEmpty() }
                                ?.let { SongGenre(id = it, label = chip.title, hl = hl) }
                        }.distinctBy { it.id }
                localDataSource.updateSongGenres(videoId, genres)
                Logger.d(TAG, "Genres for $videoId: ${genres.size}")
                genres
            } finally {
                inFlight.update { it - videoId }
            }
        }

    /** Waits, at most [PENDING_WAIT], for a lookup of [videoId] that is still running; returns at once otherwise. */
    suspend fun awaitPending(videoId: String) {
        withTimeoutOrNull(PENDING_WAIT) { inFlight.first { videoId !in it } }
    }

    companion object {
        private const val TAG = "Genres"
        private val PENDING_WAIT = 20.seconds
        private const val RADIO_PREFIX = "RDAT"
    }
}
