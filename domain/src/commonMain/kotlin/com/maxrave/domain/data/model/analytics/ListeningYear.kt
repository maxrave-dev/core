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
