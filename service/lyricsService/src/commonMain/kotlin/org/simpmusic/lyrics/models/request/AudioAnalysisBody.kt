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

package org.simpmusic.lyrics.models.request

import kotlinx.serialization.Serializable

/**
 * What the device knows about one song's audio, for `POST /v1/audio-analysis`. Only [videoId] is
 * required: a field left null is not sent, and the server keeps what it already holds for it.
 * [hl] is the language the [genres] labels were fetched in, so it travels with them only.
 */
@Serializable
data class AudioAnalysisBody(
    val videoId: String,
    val hl: String? = null,
    val loudnessDb: Double? = null,
    val lengthSeconds: Int? = null,
    val bpm: Int? = null,
    val musicKey: String? = null,
    val keyScale: String? = null,
    val genres: List<GenreBody>? = null,
) {
    /** True when there is nothing to send beyond the id. */
    fun isEmpty(): Boolean =
        loudnessDb == null &&
            lengthSeconds == null &&
            bpm == null &&
            musicKey == null &&
            keyScale == null &&
            genres.isNullOrEmpty()
}

@Serializable
data class GenreBody(
    val id: String,
    val label: String,
)
