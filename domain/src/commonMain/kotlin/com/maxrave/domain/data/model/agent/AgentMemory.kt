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

package com.maxrave.domain.data.model.agent

/** One thing the agent keeps in mind about the user, in words the user can read. [createdAt] is epoch milliseconds. */
data class AgentMemory(
    val id: Long,
    val kind: Kind,
    val text: String,
    val createdAt: Long,
) {
    /** The names are what is stored: never rename one. */
    enum class Kind {
        /** What the user likes or cannot stand, and when. */
        LIKES,

        /** Either of the two, kept after the agent has read the listening history: only for who may read that. */
        HEARD,

        /** How the user wants things done. */
        ASKED,
    }
}
