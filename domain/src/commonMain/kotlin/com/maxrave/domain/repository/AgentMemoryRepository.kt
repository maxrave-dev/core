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

import com.maxrave.domain.data.model.agent.AgentMemory
import kotlinx.coroutines.flow.Flow

/** What the agent remembers about the user from one chat to the next. It rides in backups. */
interface AgentMemoryRepository {
    /** Newest first. */
    val memories: Flow<List<AgentMemory>>

    /** Answers with the new row's id. */
    suspend fun add(
        kind: AgentMemory.Kind,
        text: String,
    ): Long

    suspend fun remove(id: Long)

    suspend fun clear()
}
