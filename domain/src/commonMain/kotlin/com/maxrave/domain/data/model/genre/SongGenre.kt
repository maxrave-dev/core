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

package com.maxrave.domain.data.model.genre

import kotlinx.serialization.Serializable

/**
 * One genre YouTube Music tags a song with: a chip above the song's radio.
 *
 * [id] is the `G…E` part of the chip's `RDATG…E` playlist id. It is the same in every language and
 * region measured on 2026-12-15 (hl=en, vi, ja; gl=US, VN), while the chip SET changes with the
 * region (one song: three chips in the US, one in Vietnam). Statistics therefore group by [id] and
 * only print [label].
 */
@Serializable
data class SongGenre(
    val id: String,
    val label: String,
    /**
     * The language ([label] is in it) of the request that returned this genre, so the label can be
     * shared with the lyrics server under the right language. Null for genres stored before it was kept.
     */
    val hl: String? = null,
)
