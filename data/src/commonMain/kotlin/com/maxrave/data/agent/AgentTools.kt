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

package com.maxrave.data.agent

import com.maxrave.data.aitools.aiTool
import com.maxrave.data.aitools.takesText
import com.maxrave.data.aitools.takesTexts
import com.maxrave.data.aitools.takesWhole
import com.maxrave.data.aitools.takesWord
import com.maxrave.domain.data.model.agent.AgentDeed
import com.maxrave.domain.data.model.aitools.AiTool
import com.maxrave.domain.data.model.aitools.AiToolAccess
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

internal const val SESSION = "listening_session"
internal const val REMEMBER = "remember"
internal const val FORGET = "forget"

internal const val LONGEST_TITLE = 40
internal const val LONGEST_NOTE = 120
internal const val LONGEST_MEMORY = 200
internal const val SESSION_SONGS = 100
internal val SESSION_ACTIONS = listOf("begin", "update", "end")
internal val MEMORY_KINDS = listOf("likes", "asked")

/** The tools that only the agent inside the app has. */
internal val SESSION_TOOL =
    aiTool(
        SESSION,
        "Listening session",
        "Music you look after, and the way to start it whenever it is meant to last for something, like work, dinner, sleep or a party, or until some time. begin starts to play the songs in ids as its queue and, with until, " +
            "stops the music at that time. From then on SimpMusic tells you when the user skips songs or when few are left. " +
            "update changes the title or the time, tells the user in a note what you did, or puts the songs in ids in the place of what plays. " +
            "end stops looking after it, and the music plays on. There is one session at a time.",
        AiToolAccess.PLAY,
        readOnly = false,
        takes =
            mapOf(
                "action" to takesWord(SESSION_ACTIONS, "What to do"),
                "title" to takesText("begin, update: two to four words in the user's language for what kind of music it is, like \"Soft, no vocals\""),
                "until" to takesText("begin, update: when the music is to stop, as HH:MM in 24 hours, at most 10 hours from now. Leave out when the user named no time"),
                "ids" to takesTexts(SESSION_SONGS, "begin, update: song: ids in the order to play them. At least 10 to begin with, 20 are better"),
                "note" to takesText("begin, update: a few words in the user's language about the music, like \"Moved to solo piano\""),
            ),
        required = listOf("action"),
    )

internal val OWN_TOOLS =
    listOf(
        aiTool(
            REMEMBER,
            "Remember",
            "Keep in mind for later chats what the user tells you about what they like, or about how they want things done. Only what lasts and has to do with music, " +
                "and not what you remember already. The user sees it and can take it back.",
            AiToolAccess.LISTEN,
            readOnly = false,
            takes =
                mapOf(
                    "kind" to takesWord(MEMORY_KINDS, "likes: what they like or cannot stand, and when. asked: how they want things done"),
                    "text" to takesText("One short sentence in the user's language"),
                ),
            required = listOf("kind", "text"),
        ),
        aiTool(
            FORGET,
            "Forget",
            "Forget one thing you remember about the user, because they say so or because it is no longer true.",
            AiToolAccess.LISTEN,
            readOnly = false,
            takes = mapOf("id" to takesWhole(1..Int.MAX_VALUE, "The number in front of it")),
            required = listOf("id"),
        ),
    )

/** As providers take a tool. Gemini refuses what it does not know, and what stands beside a schema is checked by the tools anyway. */
internal fun AiTool.toRequest(): JsonObject =
    buildJsonObject {
        put("type", "function")
        put(
            "function",
            buildJsonObject {
                put("name", name)
                put("description", description)
                put("parameters", input.withoutExtras())
            },
        )
    }

private fun JsonElement.withoutExtras(): JsonElement =
    when (this) {
        is JsonObject -> JsonObject(filterKeys { it != "additionalProperties" }.mapValues { (_, value) -> value.withoutExtras() })
        is JsonArray -> JsonArray(map { it.withoutExtras() })
        else -> this
    }

/** What the app says while a tool works, and after. Null for what the user need not hear of, or sees in another way. */
internal fun deedOf(tool: String): AgentDeed? =
    when (tool) {
        "search", "find_songs", "open_item" -> AgentDeed.SEARCH
        "discover" -> AgentDeed.DISCOVER
        "library" -> AgentDeed.LIBRARY
        "listening_stats" -> AgentDeed.HISTORY
        "lyrics" -> AgentDeed.LYRICS
        "play", "start_radio", SESSION -> AgentDeed.PLAY
        "edit_queue" -> AgentDeed.QUEUE
        "playback_control" -> AgentDeed.PLAYBACK
        "save_item" -> AgentDeed.SAVE
        "edit_playlist" -> AgentDeed.PLAYLIST
        "sound" -> AgentDeed.SOUND
        "outputs" -> AgentDeed.OUTPUT
        "show_in_app" -> AgentDeed.PAGE
        SEARCH_HELP, READ_HELP -> AgentDeed.HELP
        WEB_SEARCH -> AgentDeed.WEB
        else -> null
    }
