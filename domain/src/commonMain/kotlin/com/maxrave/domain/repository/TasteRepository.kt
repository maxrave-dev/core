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

package com.maxrave.domain.repository

import com.maxrave.domain.data.model.taste.TasteInput
import com.maxrave.domain.data.model.taste.TasteProfile
import kotlinx.coroutines.flow.Flow

/** The AI reading of the listener's taste behind the Library card. */
interface TasteRepository {
    /** The last reading, or null before the first one and after the listening history is cleared. */
    val tasteProfile: Flow<TasteProfile?>

    /**
     * Asks the configured AI provider for a reading and keeps it.
     *
     * Fails with [com.maxrave.domain.data.model.taste.TasteException]. A failure leaves the
     * previous reading stored, so a refused "Regenerate" does not take the card away.
     */
    suspend fun describeTaste(
        input: TasteInput,
        artistImages: List<String>,
    ): Result<TasteProfile>
}
