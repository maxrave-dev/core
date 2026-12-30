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

import kotlin.math.round
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * The shape of a track that AutoMix places a transition by, measured from the track's own audio
 * by [TrackStructureAnalyzer]. Every time is in milliseconds of the track's own timeline.
 */
@Serializable
data class TrackStructure(
    val version: Int = VERSION,
    val bpm: Double,
    val beatMs: Double,
    /** The first beat of every bar, in order. */
    val downbeatsMs: List<Long>,
    /** Bars where the loudness of the next four bars differs from the four before by more than 3 dB. */
    val sections: List<SectionChange>,
    /** First and last moment above -60 dBFS (Mixxx's silence threshold). */
    val firstSoundMs: Long,
    val lastSoundMs: Long,
    /**
     * The bar line closing the last bar still played near the track's usual loudness (within 10 dB
     * of the median bar): where the song's last phrase ends, before any tail or fade-out.
     */
    val musicEndMs: Long,
    /**
     * Where the intro ends, labelled by loudness: the first part when it is at least 3 dB quieter than
     * both parts after it. Null when loudness does not set an intro apart.
     */
    val introEndMs: Long? = null,
    /**
     * Where the last chorus (the last run of parts within 2 dB of the loudest: in dance music, the
     * last drop) starts. Null when loudness does not separate the parts.
     */
    val lastChorusStartMs: Long? = null,
    /**
     * Where that last chorus ends, when a quieter part (an outro) follows it, however long. Null when
     * the song ends on its chorus or loudness does not separate the parts.
     */
    val lastChorusEndMs: Long? = null,
    /**
     * Where the second half of the last drop starts: the first beat after the rest (kick and bass gone
     * for a beat or more) that splits the drop in two. Null when no rest is found in the drop.
     */
    val lastDropSecondHalfMs: Long? = null,
    /** Null when the track keeps no even beat, as music played by hand does. */
    val grid: BeatGrid? = null,
) {
    fun encode(): String = json.encodeToString(serializer(), this)

    companion object {
        /** Bump whenever the analysis changes, so results stored by an older build are measured again. */
        const val VERSION = 5

        private val json =
            Json {
                encodeDefaults = true
                ignoreUnknownKeys = true
            }

        /** Null for an empty file (a track measured before and found unusable) or an older version. */
        fun decode(text: String): TrackStructure? =
            runCatching { json.decodeFromString(serializer(), text) }
                .getOrNull()
                ?.takeIf { it.version == VERSION }
    }
}

/**
 * The beat of a track as one even grid from its first second to its last, which is how music made on a computer runs. It
 * also holds where no drum plays, unlike [TrackStructure.downbeatsMs], which wander there.
 */
@Serializable
data class BeatGrid(
    val beatMs: Double,
    /** Where a bar starts, close to the start of the track. */
    val barMs: Double,
) {
    /** The bar line closest to [ms]. */
    fun barNear(ms: Double): Double {
        val bar = beatMs * 4
        return barMs + round((ms - barMs) / bar) * bar
    }
}

@Serializable
data class SectionChange(
    val timeMs: Long,
    /** Loudness of the four bars after minus the four bars before; positive is a rise (a drop). */
    val deltaDb: Double,
)
