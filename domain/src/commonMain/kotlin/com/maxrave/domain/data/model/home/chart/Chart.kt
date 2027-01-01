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

package com.maxrave.domain.data.model.home.chart

data class Chart(
    val artists: Artists,
    val countries: Countries?,
    val listChartItem: List<ChartItemPlaylist>,
    // Null where the country's chart carries no podcast shelf (only the US one does, so far).
    val podcasts: ChartPodcasts? = null,
)

/**
 * A ranked shelf of podcast shows — the US chart's "Weekly top podcast shows". Its rows have the
 * artist chart's shape (rank, title, thumbnail, browseId), so they reuse [ItemArtist]; there,
 * [ItemArtist.subscribers] carries the show's author instead of a subscriber count.
 */
data class ChartPodcasts(
    val title: String,
    val shows: List<ItemArtist>,
)
