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

package com.maxrave.domain.data.model.aitools

import kotlinx.serialization.json.JsonObject

/** What an AI app may do with SimpMusic. [LISTEN] comes with the main switch, the others have one each. */
enum class AiToolAccess {
    /** Find and play music, see what plays and comes next, change the queue. */
    LISTEN,

    /** See and change the library: playlists, likes, saved lists, followed artists. */
    LIBRARY,

    /** Read what has been listened to. */
    HISTORY,
}

/** The user's switches. They are this install's own and in no backup. */
data class AiToolsSettings(
    val enabled: Boolean = false,
    val library: Boolean = false,
    val history: Boolean = false,
    /** AI apps on other devices may connect too, with a key. */
    val otherDevices: Boolean = false,
) {
    fun allows(access: AiToolAccess): Boolean =
        enabled &&
            when (access) {
                AiToolAccess.LISTEN -> true
                AiToolAccess.LIBRARY -> library
                AiToolAccess.HISTORY -> history
            }
}

/** One thing an AI can ask of the app. [description] and the JSON schema [input] are what the AI reads. */
data class AiTool(
    val name: String,
    val title: String,
    val description: String,
    val input: JsonObject,
    val access: AiToolAccess,
    val readOnly: Boolean,
    /** It can take something away, so an AI app should ask its user first. */
    val destructive: Boolean = false,
)

/** What the AI reads: compact JSON, or with [isError] a sentence that says what went wrong. */
data class AiToolAnswer(
    val text: String,
    val isError: Boolean = false,
)

/** What an AI changed that the user may not see happen, for the app to say so. */
enum class AiToolChange {
    QUEUE_ADDED,
    QUEUE_REMOVED,
    QUEUE_CLEARED,
    PLAYLIST_CREATED,
    PLAYLIST_ADDED,
    PLAYLIST_REMOVED,
    PLAYLIST_RENAMED,

    /** The playlist changed here, but YouTube did not take the change over. */
    PLAYLIST_NOT_ON_YOUTUBE,
    SAVED,
    UNSAVED,
    PLAYLIST_ORDERED,
    PLAYLIST_DELETED,
    SOUND_CHANGED,
}

/** A call that went well, or something an AI changed. [caller] is what the AI app calls itself: a label, not a permission. */
data class AiToolUse(
    val caller: String,
    /** Null for the call itself, which is told once as it ends. A change is told by itself, and may come after that. */
    val change: AiToolChange?,
    /** How many songs [change] is about. */
    val count: Int = 0,
    /** The playlist, song, album or artist [change] is about. */
    val name: String? = null,
)

/** What the app's window can be asked to show. Those up to [MY_PLAYLIST] go with an id, [LIBRARY] can go with an [AiLibraryList]. */
enum class AiToolViewKind {
    ALBUM,
    ARTIST,
    PLAYLIST,
    PODCAST,
    MY_PLAYLIST,
    HOME,
    SEARCH,
    LIBRARY,
    ANALYTICS,
    NOTIFICATIONS,
    SETTINGS,
    LISTEN_TOGETHER,
    QUEUE,
    LYRICS,
    VIDEO,
}

/** A page an AI wants the user to see. */
data class AiToolView(
    val kind: AiToolViewKind,
    val id: String? = null,
)

/** A list the Library makes itself. [word] is what the tools call it, [title] what its queue is called. */
enum class AiLibraryList(
    val word: String,
    val title: String,
) {
    LIKED_SONGS("liked_songs", "Favorite"),
    DOWNLOADED_SONGS("downloaded_songs", "Downloaded"),
    MOST_PLAYED("most_played", "Most Played"),
    REPLAY_MIX("replay_mix", "Replay Mix"),
}
