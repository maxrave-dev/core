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

import com.maxrave.domain.data.entities.SongEntity
import com.maxrave.domain.extension.now
import com.maxrave.domain.repository.AnalyticsRepository
import com.maxrave.domain.repository.SongRepository
import kotlinx.coroutines.flow.first
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.atTime
import kotlinx.datetime.minus

/**
 * The local Replay Mix: the songs played most in the last [REPLAY_MIX_WEEK_DAYS] days, then the
 * songs of the last [REPLAY_MIX_MONTH_DAYS] days not already in it, up to [REPLAY_MIX_LIMIT]. Both
 * windows end at midnight today, so the list stays the same all day and changes once a day. Used by
 * the Replay Mix list, by the card in Library that previews it and by Siri, so that they always agree.
 */
suspend fun loadReplayMixSongs(
    analyticsRepository: AnalyticsRepository,
    songRepository: SongRepository,
): List<SongEntity> {
    val today = now().date
    val end = today.atTime(0, 0)
    val ranked =
        listOf(REPLAY_MIX_WEEK_DAYS, REPLAY_MIX_MONTH_DAYS).flatMap { days ->
            analyticsRepository
                .queryTopPlayedSongsInRange(today.minus(days, DateTimeUnit.DAY).atTime(0, 0), end)
                .first()
        }
    val ids = ranked.map { it.videoId }.distinct()
    if (ids.isEmpty()) return emptyList()
    // Keeps the ranking order and drops songs whose row is gone.
    return songRepository.getSongsByListVideoId(ids).first().take(REPLAY_MIX_LIMIT)
}

private const val REPLAY_MIX_WEEK_DAYS = 7
private const val REPLAY_MIX_MONTH_DAYS = 30
private const val REPLAY_MIX_LIMIT = 100
