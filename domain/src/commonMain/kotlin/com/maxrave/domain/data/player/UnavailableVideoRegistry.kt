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

package com.maxrave.domain.data.player

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update

/**
 * The videos YouTube answered "unavailable" for, for example because they were removed. The stream
 * repository marks a video here when YouTube says so and clears it when its stream resolves, and
 * the player reads it to tell a track that will never load from one that failed for a passing
 * reason, such as the network (#3027).
 *
 * In memory, like [LiveStreamRegistry]: the next resolution asks YouTube again anyway.
 */
object UnavailableVideoRegistry {
    private val unavailableVideoIds = MutableStateFlow<Set<String>>(emptySet())

    fun isUnavailable(videoId: String): Boolean = videoId in unavailableVideoIds.value

    fun recordAvailability(
        videoId: String,
        unavailable: Boolean,
    ) = unavailableVideoIds.update { if (unavailable) it + videoId else it - videoId }
}
