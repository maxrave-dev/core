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

package com.maxrave.domain.data.model.analytics

import kotlinx.datetime.LocalDate

/**
 * One calendar year of listening, for the Analytics calendar and its milestones. Counts every
 * device's plays, as the rest of Analytics does.
 */
data class ListeningYear(
    val year: Int,
    /** Days with no play are absent. */
    val playsByDay: Map<LocalDate, Int> = emptyMap(),
    /** Minutes, songs, artists, in that order. */
    val milestones: List<ListeningMilestone> = emptyList(),
) {
    val plays: Int get() = playsByDay.values.sum()
    val activeDays: Int get() = playsByDay.size
}

/**
 * How far the year has come on one measure, Apple Music Replay style: the highest threshold passed,
 * the day it was passed, and the next one.
 */
data class ListeningMilestone(
    val kind: Kind,
    /** The year's total so far: minutes heard, or distinct songs or artists played. */
    val total: Long,
    /** Null until the first threshold is passed. */
    val reached: Long?,
    val reachedOn: LocalDate?,
    /** Null past the last threshold. */
    val next: Long?,
) {
    enum class Kind { MINUTES, SONGS, ARTISTS }
}
