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

package org.simpmusic.autoeq

/** One line of AutoEq's `results/INDEX.md`. */
data class AutoEqIndexEntry(
    /** Folder path under `results/`, percent-encoded exactly as the index writes it. */
    val path: String,
    val name: String,
    val source: String,
    val rig: String?,
)

/** Gains for AutoEq's ten fixed bands, plus the preamp its own header asks for. */
data class AutoEqCurveData(
    val bandsDb: List<Float>,
    val preampDb: Float,
)

/** Outcome of asking GitHub for the index. */
sealed interface AutoEqIndexResult {
    /** The server answered 304: what is cached is still current. */
    data object NotModified : AutoEqIndexResult

    data class Updated(
        val entries: List<AutoEqIndexEntry>,
        val etag: String?,
    ) : AutoEqIndexResult

    data class Failed(
        val reason: String,
    ) : AutoEqIndexResult
}
