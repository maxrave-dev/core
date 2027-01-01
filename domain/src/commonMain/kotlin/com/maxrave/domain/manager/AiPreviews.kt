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

package com.maxrave.domain.manager

import com.maxrave.domain.data.model.aitools.AiPreview
import com.maxrave.domain.data.model.aitools.AiPreviewAnswer
import kotlinx.coroutines.flow.StateFlow

/** The change an AI wants to make to a playlist, held back until the user has seen it. */
interface AiPreviews {
    /** To be collected by what shows it alone: while nobody does, there is no window to ask in. */
    val pending: StateFlow<AiPreview?>

    /** False when the one called [id] is not waited for any more, which does nothing. */
    fun answer(
        id: Long,
        answer: AiPreviewAnswer,
    ): Boolean
}
