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

package com.maxrave.data.mediaservice

import com.maxrave.domain.data.player.PlayerConstants
import com.maxrave.domain.mediaservice.player.MediaPlayerInterface
import kotlin.concurrent.Volatile

/**
 * Tells whether a track change ends a real listen, so that Analytics does not count a song nobody
 * heard: the queue restored at startup, or a paused seek, publishes a position without playing (#2782).
 */
internal class HeardTrack(
    private val player: MediaPlayerInterface,
) {
    @Volatile
    private var heard = false

    /** From the handler's progress loop, which also runs while a track that was asked to play still loads. */
    fun onTick() {
        if (player.isPlaying) heard = true
    }

    /**
     * True when the track before was played and is now over. The same track loaded again (the restored
     * queue, a retry after an error, a Cast handoff) goes on with the same listen, unless Repeat starts it over.
     */
    fun onTransition(
        fromMediaId: String,
        toMediaId: String?,
        anotherCopy: Boolean = false,
    ): Boolean {
        val startsOver =
            when (player.repeatMode) {
                PlayerConstants.REPEAT_MODE_ONE -> true
                PlayerConstants.REPEAT_MODE_ALL -> player.mediaItemCount == 1
                else -> false
            }
        if (toMediaId == fromMediaId && !anotherCopy && !startsOver) return false
        return heard.also { heard = false }
    }
}
