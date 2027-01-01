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

package com.maxrave.data.player.engine

import com.maxrave.domain.mediaservice.player.MusicLevels
import platform.Foundation.NSLock

/**
 * How loud the bands of the tracks played last are, measured from what the decks decode, as Android's PlaybackWaveforms
 * does: the bars beside a song follow it from its first second, not once its whole file is there.
 */
internal class HeardLevels {
    private val lock = NSLock()
    private val tracks = LinkedHashMap<String, MusicLevels>()

    /** [count] frames of both channels from [from] on, the first of them heard at [startFrame] of the track. */
    fun add(
        mediaId: String,
        startFrame: Long,
        left: FloatArray,
        right: FloatArray,
        from: Int,
        count: Int,
    ) = locked {
        val levels =
            tracks.getOrPut(mediaId) {
                if (tracks.size >= MAX_TRACKS) tracks.remove(tracks.keys.first())
                MusicLevels()
            }
        for (index in 0 until count) {
            val timeUs = (startFrame + index) * 1_000_000L / ENGINE_SAMPLE_RATE
            levels.add(timeUs, (left[from + index] + right[from + index]) / 2f, ENGINE_SAMPLE_RATE)
        }
    }

    fun at(
        mediaId: String,
        positionMs: Long,
    ): FloatArray? = locked { tracks[mediaId]?.at(positionMs) }

    private inline fun <T> locked(work: () -> T): T {
        lock.lock()
        try {
            return work()
        } finally {
            lock.unlock()
        }
    }

    private companion object {
        /** The one playing, the one a crossfade brings in, and those just before them. */
        const val MAX_TRACKS = 4
    }
}
