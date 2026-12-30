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

/** The app reports where the track before was for a moment after a new one began. */
private const val SETTLES_MS = 2_000L

/** AutoMix brings in the next song up to 45 s early, which is no skip. */
private const val NEAR_THE_END_MS = 60_000L
private const val BARELY_HEARD_MS = 30_000L
internal const val LOOKED_AT = 3
private const val TOO_MANY = 2

/** Tells the songs a user skips from those that were heard, and when it is time to change the music. */
internal class RunWatch {
    private var began = 0L
    private var position = 0L
    private var last = emptyList<Boolean>()

    fun onBegin(now: Long) {
        began = now
        position = 0
    }

    fun onPosition(
        now: Long,
        position: Long,
    ) {
        if (now - began >= SETTLES_MS) this.position = position
    }

    /** How much is left of the song that plays now, nothing when its length is not known. */
    fun left(lengthMs: Long): Long = (lengthMs - position).coerceAtLeast(0)

    /** Whether it would be a skip to leave the song that plays now. The songs of some shelves come without their length. */
    fun isSkip(lengthMs: Long): Boolean =
        if (lengthMs <= 0) position < BARELY_HEARD_MS else position < lengthMs / 2 && lengthMs - position > minOf(NEAR_THE_END_MS, lengthMs / 2)

    /** Whether the song that was playing was skipped. */
    fun onLeft(lengthMs: Long): Boolean {
        val isSkip = isSkip(lengthMs)
        last = (last + isSkip).takeLast(LOOKED_AT)
        return isSkip
    }

    /** Whether most of the last songs were skipped. The count begins again once this was true. */
    fun isWrong(): Boolean = (last.count { it } >= TOO_MANY).also { if (it) last = emptyList() }
}
