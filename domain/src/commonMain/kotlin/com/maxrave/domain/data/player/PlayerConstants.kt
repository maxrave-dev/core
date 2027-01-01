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

/**
 * Player constants to avoid Media3 dependencies
 */
object PlayerConstants {
    // Playback states
    const val STATE_IDLE = 1
    const val STATE_BUFFERING = 2
    const val STATE_READY = 3
    const val STATE_ENDED = 4

    // Repeat modes
    const val REPEAT_MODE_OFF = 0
    const val REPEAT_MODE_ONE = 1
    const val REPEAT_MODE_ALL = 2

    // Media item transition reasons
    const val MEDIA_ITEM_TRANSITION_REASON_REPEAT = 0
    const val MEDIA_ITEM_TRANSITION_REASON_AUTO = 1
    const val MEDIA_ITEM_TRANSITION_REASON_SEEK = 2
    const val MEDIA_ITEM_TRANSITION_REASON_PLAYLIST_CHANGED = 3

    // Player error
    const val ERROR_CODE_TIMEOUT = 1003

    // Audio session
    const val AUDIO_SESSION_ID_UNSET = 0

    // Selection flags
    const val SELECTION_FLAG_DEFAULT = 1
}