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

package com.maxrave.domain.mediaservice.automix

import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Two tracks on one tempo through a whole blend, their beats on top of each other. The tempo glides evenly from the
 * outgoing track's own to the incoming one's (Bittner et al., "Automatic Playlist Sequencing and Transitions", ISMIR
 * 2017, 4.2), so each is stretched the most while it is hardly heard.
 */
data class BeatMatch(
    /** What the outgoing track's speed comes to. The incoming one begins at 1 / of it. */
    val ratio: Double,
    /** Two places that are heard together, each in its track's own time. From one pair follow all the others. */
    val outgoingMs: Double,
    val incomingMs: Double,
    /** One beat of the pair, in the incoming track's time. */
    val beatMs: Double,
) {
    fun outgoingSpeed(progress: Float): Float = (1 + (ratio - 1) * progress).toFloat()

    fun incomingSpeed(outgoingSpeed: Float): Float = (outgoingSpeed / ratio).toFloat()

    /** Where the incoming track is when the outgoing one is at [outgoing], whatever the speeds were on the way. */
    fun incomingAt(outgoing: Double): Double = incomingMs + (outgoing - outgoingMs) / ratio
}

/**
 * Holds the incoming track on the beat of the outgoing one. No player starts at the moment it is told to, and none tells
 * how late it was: so both are asked where they are, and the incoming one runs a little faster or slower until it is right.
 */
class BeatLock(
    private val match: BeatMatch,
) {
    /** The whole beats it came in late. They are left as they are: catching up on them would be heard. */
    private var beatsLate: Int? = null
    private var lastOutgoingMs: Double? = null
    private var lastIncomingMs = 0.0

    /** How far behind it was when it was first asked, null before that, and is now, in ms. */
    var firstBehindMs: Double? = null
        private set
    var behindMs = 0.0
        private set

    /** What the incoming track's speed is to be multiplied by until this is asked again. */
    fun correction(
        outgoingMs: Double,
        incomingMs: Double,
    ): Float {
        // Not under way yet.
        if (incomingMs - match.incomingMs < UNDER_WAY_MS) return 1f
        val outgoingRun = lastOutgoingMs?.let { outgoingMs - it }
        val incomingRun = incomingMs - lastIncomingMs
        lastOutgoingMs = outgoingMs
        lastIncomingMs = incomingMs
        // One of them has stood still: the outgoing track is over, which a fade can outlast, or either had to wait for more.
        if (outgoingRun != null && (outgoingRun <= 0 || incomingRun <= 0 || abs(outgoingRun / match.ratio - incomingRun) > STOOD_STILL_MS)) {
            beatsLate = null
            return 1f
        }
        val behind = match.incomingAt(outgoingMs) - incomingMs
        if (firstBehindMs == null) firstBehindMs = behind
        val late = beatsLate ?: (behind / match.beatMs).roundToInt().also { beatsLate = it }
        behindMs = behind - late * match.beatMs
        if (abs(behindMs) < CLOSE_ENOUGH_MS) return 1f
        return (1 + (behindMs / CORRECTED_WITHIN_MS).coerceIn(-MOST, MOST)).toFloat()
    }

    companion object {
        /** A player that has only just begun does not know yet where it is. */
        const val ASKED_AFTER_MS = 700L

        private const val UNDER_WAY_MS = 300.0
        private const val STOOD_STILL_MS = 100.0

        // Two hits this close are heard as one.
        private const val CLOSE_ENOUGH_MS = 8.0
        private const val CORRECTED_WITHIN_MS = 1_500.0

        // Only half a beat off, so soon after the start that it is hardly heard, comes to this much.
        private const val MOST = 0.1
    }
}
