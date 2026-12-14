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
