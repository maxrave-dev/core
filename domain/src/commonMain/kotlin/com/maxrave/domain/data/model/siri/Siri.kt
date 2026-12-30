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

package com.maxrave.domain.data.model.siri

/** Something Siri can name. [id] is the one the AI tools use, such as `song:…`, `album:…`, `my_playlist:…` or `library:replay_mix`. */
data class SiriItem(
    val id: String,
    val title: String,
    val by: String = "",
)

/** Nothing was done. It carries a reason and no words: Siri says them in the language it speaks. */
class SiriFailure(val reason: Reason) : Exception(reason.name) {
    enum class Reason {
        /** The user has not let Siri control SimpMusic. */
        OFF,

        /** It needs something the user has not ticked for Siri. */
        NOT_TICKED,
        NOT_FOUND,

        /** The list has no songs yet. */
        EMPTY,
        NOTHING_PLAYING,

        /** "Play" with no queue to go on with. */
        NO_QUEUE,

        /** "Downloaded music only" is on. */
        DOWNLOADED_ONLY,
        UNREACHABLE,

        /** It was started, and cannot be heard yet. */
        LOADING,

        /** A guest of a Listen Together room does not decide what plays. */
        GUEST,
        FAILED,
    }
}
