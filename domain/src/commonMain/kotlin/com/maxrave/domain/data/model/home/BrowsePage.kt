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

package com.maxrave.domain.data.model.home

import com.maxrave.domain.data.model.mood.MoodItem

/**
 * The page a home section's "More" endpoint opens when YouTube does not name it an album,
 * playlist, artist or podcast. Every shelf is flattened into one list, as Metrolist's
 * YouTubeBrowseScreen does, so [contents] carries no section titles.
 */
data class BrowsePage(
    val title: String?,
    val contents: List<Content>,
    /** Mood & genre buttons (`musicNavigationButtonRenderer`) — all that `FEmusic_moods_and_genres` holds. */
    val moods: List<MoodItem>,
)
