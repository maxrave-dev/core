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

import com.maxrave.domain.data.model.agent.AgentState
import kotlinx.coroutines.flow.StateFlow

/** The agent the user talks to. There is one chat at a time, and it lives as long as the app does. */
interface AgentChat {
    val state: StateFlow<AgentState>

    /**
     * Asks for something. While a change to a playlist waits for the user, it is what they want to be different about it.
     * False when the agent is still at the last thing: it hears one at a time.
     */
    fun send(text: String): Boolean

    /** Ends what the agent does right now. What it has done already stays. */
    fun stop()

    /** Goes on where the last request to the AI failed. */
    fun retry()

    /** Forgets this chat and everything it looks after. The music plays on, and still stops when it was to stop. */
    fun newChat()

    /** Other music for the same thing, without a word from the user. */
    fun changeRun()

    /** Ends the run and pauses the music. */
    fun stopRun()

    /** The user has looked at the chat. */
    fun seen()

    /** Plays the song at [index] of the songs in the line [lineId]. */
    fun play(
        lineId: Long,
        index: Int,
    )

    /** Makes a playlist of the songs in the line [lineId]. */
    fun save(lineId: Long)

    /** Takes back what the agent has remembered in the line [lineId]. */
    fun forget(lineId: Long)
}
