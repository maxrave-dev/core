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

interface SystemRemoteCommandListener {
    fun onPlay()

    fun onPause()

    fun onTogglePlayPause()

    fun onStop()

    fun onNextTrack()

    fun onPreviousTrack()

    fun onSeekForward()

    fun onSeekBackward()

    fun onChangePlaybackPosition(positionSeconds: Double)

    fun onLike()
}

/**
 * Data class for Now Playing info
 */
data class SystemNowPlayingInfo(
    val title: String,
    val artist: String,
    val album: String = "",
    val durationSeconds: Double,
    val elapsedTimeSeconds: Double = 0.0,
    val playbackRate: Double = 1.0,
    val artworkUrl: String? = null,
    val queueIndex: Int = 0,
    val queueCount: Int = 1,
)

interface SystemMediaBridge {
    fun initialize(): Boolean
    fun setRemoteCommandListener(listener: SystemRemoteCommandListener)
    fun updateNowPlayingInfo(info: SystemNowPlayingInfo)
    /** [storedFile] is the cover's file in the app's own store, when it is there: a downloaded song has it offline too. */
    suspend fun loadAndSetArtwork(
        url: String,
        storedFile: String?,
    )
    fun updatePlaybackState(isPlaying: Boolean)
    fun updateCommandsEnabled(hasNext: Boolean, hasPrevious: Boolean, canSeek: Boolean)
    fun updateElapsedTime(seconds: Double, rate: Double, durationSeconds: Double)
    fun updateLiked(liked: Boolean)
    fun clearNowPlayingInfo()
    fun release()
}

