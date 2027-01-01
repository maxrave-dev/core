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

package com.maxrave.domain.data.model.lyrics

import com.maxrave.domain.data.model.metadata.Lyrics

/** A copy of a song's lyrics the user can pick, with the song as its source names it. */
data class LyricsCandidate(
    val source: LyricsSource,
    val title: String,
    val artist: String,
    val durationSeconds: Int?,
    val lyrics: Lyrics,
)

/** What one source had for a search. [failed] tells a source that could not be asked from one with nothing. */
data class LyricsSourceAnswer(
    val source: LyricsSource,
    val candidates: List<LyricsCandidate>,
    val failed: Boolean = false,
)
