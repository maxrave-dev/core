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

package com.maxrave.domain.data.model.mood

import kotlinx.serialization.Serializable

/**
 * "Moods & Genres" browse result, kept as the list of sections YouTube actually returned.
 *
 * Deliberately NOT split into fixed `moodsMoments` / `genres` fields: the number and order of
 * sections is not stable. A signed-in account gets an extra "For you" section pushed in front,
 * which shifted every index by one — the app then labelled "For you" as Moods, "Moods & moments"
 * as Genres, and dropped the real Genres section entirely. ytmusicapi keys its result by section
 * title for exactly this reason.
 */
@Serializable
data class Mood(
    val sections: List<MoodSection>,
)

@Serializable
data class MoodSection(
    /** Section heading exactly as YouTube localised it, e.g. "Genres" / "Dòng nhạc". */
    val title: String,
    val items: List<MoodItem>,
)

@Serializable
data class MoodItem(
    val title: String,
    val params: String,
    /** `solid.leftStripeColor` from the API — full ARGB, so it maps straight onto Compose Color. */
    val stripeColor: Long,
)
