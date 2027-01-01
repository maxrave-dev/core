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

/**
 * "Pause when muted": pauses as the volume reaches zero, and plays again when it comes back, but only
 * if it was the mute that paused. Each handler feeds it the volume its platform has: the device's on
 * Android and iOS; on Desktop the app's own, and the computer's default output unless a device was
 * picked in the app.
 */
internal class PauseWhenMuted(
    private val player: MediaPlayerInterface,
) {
    /** The setting. Switching it forgets what came before, so it never acts on a mute from earlier. */
    var enabled = false
        set(value) {
            if (field == value) return
            field = value
            wasMuted = null
            pausedByMute = false
        }

    /** Null until the first volume is read: being muted already is not a change. */
    private var wasMuted: Boolean? = null
    private var pausedByMute = false

    /** [isRemote]: the sound comes out of a Cast receiver, so this device's volume says nothing about it. */
    fun onVolume(
        muted: Boolean,
        isRemote: Boolean = false,
    ) {
        val before = wasMuted
        wasMuted = muted
        // A Listen Together room plays and pauses together, so a mute here must not stop it.
        if (!enabled || isRemote || player.crossfadeSuppressed || before == null || before == muted) return
        if (muted && player.playWhenReady && hasSomethingToPause()) {
            pausedByMute = true
            player.pause()
        } else if (!muted && pausedByMute) {
            pausedByMute = false
            player.play()
        }
    }

    /**
     * Nothing loaded, or the queue already over: nothing plays, so nothing is paused, and the unmute must not
     * start anything. Both players replay the last track when told to play at the end of the queue.
     */
    private fun hasSomethingToPause(): Boolean =
        player.playbackState.let { it == PlayerConstants.STATE_READY || it == PlayerConstants.STATE_BUFFERING }

    /** Started by anything else, muted or not: the mute no longer owns this pause. */
    fun onPlaying() {
        pausedByMute = false
    }
}
