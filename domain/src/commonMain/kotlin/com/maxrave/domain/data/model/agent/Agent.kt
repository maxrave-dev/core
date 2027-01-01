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

import com.maxrave.domain.data.model.aitools.AiCaller
import com.maxrave.domain.data.model.aitools.AiPreview
import com.maxrave.domain.data.model.browse.album.Track

/** What the agent does on the way to an answer, for the app to say in its own words. */
enum class AgentDeed {
    /** Nothing but thinking: never kept as a line. */
    THINK,
    SEARCH,
    DISCOVER,
    LIBRARY,
    HISTORY,
    LYRICS,
    PLAY,
    QUEUE,
    PLAYBACK,
    SAVE,
    PLAYLIST,
    SOUND,
    OUTPUT,
    PAGE,
    HELP,
    WEB,

    /** The web could not be searched, or not without a key of the user's own: said, as the answer is a poorer one. */
    WEB_FAILED,
    WEB_NO_KEY,
}

/** One thing that happened in a [AgentRun]. [at] is epoch milliseconds. */
data class AgentRunEvent(
    val at: Long,
    val kind: Kind,
    val count: Int = 0,
    /** What the agent says about it, in the user's language. */
    val note: String? = null,
    /** Artwork of up to four of the songs it is about. */
    val covers: List<String> = emptyList(),
) {
    enum class Kind {
        QUEUED,
        ADDED,
        REMOVED,
        SKIPPED,

        /** Nothing but [note]. */
        NOTE,
    }
}

/** Music the agent looks after: for something, and mostly until some time. Times are epoch milliseconds. */
data class AgentRun(
    val id: Long,
    val title: String,
    val startedAt: Long,
    /** When the music stops, which the sleep timer does. Null when it has no end. */
    val until: Long? = null,
    val events: List<AgentRunEvent> = emptyList(),
    /** The songs that were played in it, in their order. */
    val played: List<Track> = emptyList(),
    /** Null while it goes on. */
    val endedAt: Long? = null,
)

/** One line of the chat. */
sealed interface AgentLine {
    val id: Long

    data class Asked(
        override val id: Long,
        val text: String,
    ) : AgentLine

    data class Said(
        override val id: Long,
        val text: String,
    ) : AgentLine

    data class Did(
        override val id: Long,
        val deed: AgentDeed,
    ) : AgentLine

    /** What was started to play. */
    data class Songs(
        override val id: Long,
        val name: String,
        val songs: List<Track>,
        val isSaved: Boolean = false,
    ) : AgentLine

    data class Remembered(
        override val id: Long,
        val memory: AgentMemory,
        val isUndone: Boolean = false,
    ) : AgentLine

    data class Run(
        override val id: Long,
        val run: AgentRun,
        val isSaved: Boolean = false,
    ) : AgentLine
}

/** How many of the songs the user has said yes to have been added to a playlist. */
data class AgentAdding(
    val done: Int,
    val total: Int,
)

/** The one chat there is. It is gone with the app. */
data class AgentState(
    val lines: List<AgentLine> = emptyList(),
    /** What the agent does right now, null while it does nothing. */
    val doing: AgentDeed? = null,
    /** How far it is, for songs that go into a playlist one by one. */
    val adding: AgentAdding? = null,
    /** The run that goes on. */
    val run: AgentRun? = null,
    val problem: AgentProblem? = null,
    /** What the provider said about [problem]. */
    val said: String? = null,
    /** An answer the user has not looked at yet. */
    val isUnseen: Boolean = false,
) {
    val isWorking: Boolean get() = doing != null
}

/** What the agent's button tells of it. */
enum class AgentMood {
    IDLE,
    WORKING,
    WAITING,
    RUN,
    DONE,
    FAILED,
}

fun AgentState.mood(pending: AiPreview?): AgentMood =
    when {
        pending?.from == AiCaller.AGENT -> AgentMood.WAITING
        isWorking -> AgentMood.WORKING
        isUnseen && problem != null -> AgentMood.FAILED
        isUnseen -> AgentMood.DONE
        run != null -> AgentMood.RUN
        else -> AgentMood.IDLE
    }
