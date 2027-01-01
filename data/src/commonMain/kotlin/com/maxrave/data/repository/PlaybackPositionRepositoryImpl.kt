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

package com.maxrave.data.repository

import com.maxrave.data.db.datasource.LocalDataSource
import com.maxrave.domain.data.entities.PlaybackPositionEntity
import com.maxrave.domain.data.model.playback.TrackPosition
import com.maxrave.domain.repository.PlaybackPositionRepository
import com.maxrave.domain.repository.PlaybackPositionRepository.Companion.LONG_TRACK_MS
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlin.time.Clock

/** Tracks kept; the one saved longest ago goes first. */
private const val MAX_POSITIONS = 200

/** Under this the listener has only just started: nothing worth coming back to. */
private const val MIN_POSITION_MS = 10_000L

/**
 * What is left once a track counts as finished. A minute rather than a few seconds because AutoMix
 * starts bringing in the next track up to 45 seconds before the end.
 */
private const val FINISHED_WITHIN_MS = 60_000L

internal class PlaybackPositionRepositoryImpl(
    private val localDataSource: LocalDataSource,
) : PlaybackPositionRepository {
    /** Held while a position is written, and guards [savingPaused]. */
    private val saveLock = Mutex()
    private var savingPaused = false

    override val positions: Flow<Map<String, TrackPosition>> =
        localDataSource
            .getPlaybackPositions()
            .map { rows -> rows.associate { it.videoId to TrackPosition(it.positionMs, it.durationMs) } }
            .flowOn(Dispatchers.IO)

    override suspend fun save(
        videoId: String,
        positionMs: Long,
        durationMs: Long,
        isPodcast: Boolean,
    ) {
        if (positionMs < MIN_POSITION_MS || durationMs <= 0L) return
        if (!isPodcast && durationMs < LONG_TRACK_MS) return
        withContext(Dispatchers.IO) {
            saveLock.withLock {
                if (savingPaused) return@withLock
                if (durationMs - positionMs <= FINISHED_WITHIN_MS) {
                    localDataSource.deletePlaybackPosition(videoId)
                } else {
                    localDataSource.savePlaybackPosition(
                        PlaybackPositionEntity(videoId, positionMs, durationMs, Clock.System.now().toEpochMilliseconds()),
                        limit = MAX_POSITIONS,
                    )
                }
            }
        }
    }

    override suspend fun setSavingPaused(paused: Boolean) = saveLock.withLock { savingPaused = paused }
}
