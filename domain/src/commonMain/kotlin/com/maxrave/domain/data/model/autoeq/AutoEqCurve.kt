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

package com.maxrave.domain.data.model.autoeq

/**
 * A correction curve resolved from an AutoEq profile, ready to hand to the equalizer.
 *
 * [bandsDb] holds ten gains in the band order the equalizer already uses. AutoEq generates its
 * fixed-band output at the same ISO octave centres, the same Q, and within the same ±12 dB, so
 * nothing is interpolated or clamped on the way in — see the parser for the citation.
 */
data class AutoEqCurve(
    val bandsDb: List<Float>,
    val preampDb: Float,
)
