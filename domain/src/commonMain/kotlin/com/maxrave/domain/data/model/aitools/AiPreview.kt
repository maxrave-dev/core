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

import com.maxrave.domain.data.model.browse.album.Track

enum class AiPreviewKind {
    CREATE,
    ADD,
    REMOVE,
    RENAME,
    MOVE,
    ORDER,
    DELETE,
}

/** A change to a playlist that is not made before the user has seen it and said yes. */
data class AiPreview(
    /** New for each one, so that an answer never counts for another. */
    val id: Long,
    val from: AiCaller,
    /** What the AI app calls itself. */
    val caller: String,
    val kind: AiPreviewKind,
    /** The playlist's name: the one it is to get for [AiPreviewKind.CREATE], the one it has for the others. */
    val name: String,
    /** The name it is to get, for [AiPreviewKind.RENAME]. */
    val newName: String? = null,
    /** For [AiPreviewKind.MOVE], the song it is to come after. Null: it goes to the top. */
    val after: String? = null,
    /** The songs that are added, taken out or moved, or the first ones of the new order: [total] tells how many there are. */
    val songs: List<Track> = emptyList(),
    /** How many songs the playlist has now. */
    val total: Int = 0,
) {
    /** Whether single songs can be left out: a new order has to have them all. */
    val canLeaveOut: Boolean get() = kind in LEAVES_OUT && songs.size > 1

    private companion object {
        val LEAVES_OUT = setOf(AiPreviewKind.CREATE, AiPreviewKind.ADD, AiPreviewKind.REMOVE)
    }
}

/** What the user made of an [AiPreview]. */
data class AiPreviewAnswer(
    val accepted: Boolean,
    /** Another name for a new playlist. */
    val name: String? = null,
    /** The places in [AiPreview.songs] that are to be left out. */
    val without: Set<Int> = emptySet(),
    /** With a no: what the user wants to be different, in their own words. */
    val said: String? = null,
)
