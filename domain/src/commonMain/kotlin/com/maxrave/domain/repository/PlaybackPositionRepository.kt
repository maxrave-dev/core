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

package com.maxrave.domain.repository

import com.maxrave.domain.data.model.playback.TrackPosition
import kotlinx.coroutines.flow.Flow

/** Where podcast episodes and long tracks stopped. */
interface PlaybackPositionRepository {
    /** By video id. A track played to its end is not in it. */
    val positions: Flow<Map<String, TrackPosition>>

    /**
     * Keeps [positionMs] for a podcast, or for a track of at least [LONG_TRACK_MS]. Within the last
     * minute the track counts as finished and its position is dropped, so it starts over next time.
     */
    suspend fun save(
        videoId: String,
        positionMs: Long,
        durationMs: Long,
        isPodcast: Boolean,
    )

    /**
     * Stops saving, or starts it again. A save in progress is done once this returns, so the database file
     * can be replaced: a long track playing meanwhile keeps asking for a save every few seconds.
     */
    suspend fun setSavingPaused(paused: Boolean)

    companion object {
        const val LONG_TRACK_MS = 10 * 60 * 1000L
    }
}
