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

package com.maxrave.domain.data.model.metadata

import kotlinx.serialization.Serializable

@Serializable
data class Lyrics(
    val error: Boolean = false,
    val lines: List<Line>?,
    val syncType: String?,
    val simpMusicLyrics: SimpMusicLyrics? = null,
    /** The provider's id for these lyrics, or [lyricsContentId] for one that gives none; null for the user's own. */
    val id: String? = null,
    /** Who gave them to SimpMusic Lyrics, for lyrics that come from there under a name. */
    val contributor: String? = null,
)

/** The id of lyrics whose provider gives none: their timing and text, so a changed copy gets a new id. */
fun lyricsContentId(lines: List<Line>?): String =
    lines
        .orEmpty()
        .joinToString("\n") { "${it.startTimeMs} ${it.words}" }
        .hashCode()
        .toUInt()
        .toString(16)

@Serializable
data class SimpMusicLyrics(
    val id: String,
    val vote: Int,
)