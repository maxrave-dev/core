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

import com.maxrave.domain.data.model.aitools.AiCaller
import com.maxrave.domain.data.model.aitools.AiTool
import com.maxrave.domain.data.model.aitools.AiToolAccess
import com.maxrave.domain.data.model.aitools.AiToolAnswer
import com.maxrave.domain.data.model.aitools.AiToolUse
import com.maxrave.domain.data.model.aitools.AiToolView
import com.maxrave.domain.data.model.aitools.AiToolsSettings
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.serialization.json.JsonObject

/**
 * What an AI may ask of the app. A tool does what the user's own click does, through the same functions and with the
 * same result.
 */
interface AiToolsRepository {
    val settings: Flow<AiToolsSettings>

    suspend fun update(change: (AiToolsSettings) -> AiToolsSettings)

    /** The tools [caller] may use now, none while its main switch is off. */
    fun tools(caller: AiCaller): Flow<List<AiTool>>

    /** Every call that went well, as it ends, and every change as it is made. */
    val uses: SharedFlow<AiToolUse>

    /** Pages for the window to open. To be collected by that alone: while nobody does, there is no window to ask. */
    val views: SharedFlow<AiToolView>

    /** The own playlists an AI has added songs to, taken them out of or moved them in, for an open page to read them anew. */
    val reordered: SharedFlow<Long>

    /**
     * Never throws but for its own cancellation. What the call needs is asked of the switches as it begins, right
     * before it changes anything, and before the answer goes out; so is [stillOpen], which says whether the way the
     * call came by is still there.
     *
     * [granted] counts beside what is ticked, while the main switch is on, and [agreed] says that the user has seen this very
     * change and said yes, so that it is not shown once more. Both are for the app's own code alone, where the user has asked
     * for the thing in person, and never for a caller from outside.
     *
     * [onAdded] hears how many of how many songs a playlist has got so far.
     */
    suspend fun call(
        name: String,
        arguments: JsonObject,
        caller: String,
        from: AiCaller = AiCaller.OUTSIDE,
        stillOpen: () -> Boolean = { true },
        granted: Set<AiToolAccess> = emptySet(),
        agreed: Boolean = false,
        extendsQueue: Boolean = false,
        onAdded: (done: Int, total: Int) -> Unit = { _, _ -> },
    ): AiToolAnswer
}
