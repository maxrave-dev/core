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

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlin.math.PI
import kotlin.time.TimeSource

private val eightDTimeOrigin = TimeSource.Monotonic.markNow()

/**
 * One playback-wide orbit shared by the current, incoming and precached players. There is no timer:
 * the phase is evaluated when needed. Track changes and seeks do not own or reset this clock.
 * Immutable CAS-updated snapshots allow UI/service and audio threads to meet without an audio lock.
 */
class EightDOrbit(
    private val nowNanos: () -> Long = { eightDTimeOrigin.elapsedNow().inWholeNanoseconds },
) {
    data class Snapshot(
        val effect: EightDEffect?,
        val phaseRadians: Double,
        val playing: Boolean,
        val revision: Long,
    )

    private data class State(
        val effect: EightDEffect? = null,
        val phase: Double = 0.0,
        val atNanos: Long = 0,
        val playing: Boolean = false,
        val revision: Long = 0,
    ) {
        fun phaseAt(now: Long): Double =
            if (!playing || effect == null) {
                phase
            } else {
                wrapPhase(phase + effect.radiansPerSecond * (now - atNanos).coerceAtLeast(0) / 1_000_000_000.0)
            }
    }

    private val state = MutableStateFlow(State(atNanos = nowNanos()))

    fun setEffect(value: EightDEffect?) {
        val normalized = value?.normalized()
        state.update { previous ->
            if (previous.effect == normalized) {
                previous
            } else {
                val now = nowNanos()
                previous.copy(effect = normalized, phase = previous.phaseAt(now), atNanos = now, revision = previous.revision + 1)
            }
        }
    }

    fun setPlaying(playing: Boolean) {
        state.update { previous ->
            if (previous.playing == playing) {
                previous
            } else {
                val now = nowNanos()
                previous.copy(playing = playing, phase = previous.phaseAt(now), atNanos = now, revision = previous.revision + 1)
            }
        }
    }

    fun snapshot(): Snapshot {
        val value = state.value
        return Snapshot(value.effect, value.phaseAt(nowNanos()), value.playing, value.revision)
    }

    companion object {
        fun wrapPhase(value: Double): Double {
            val cycle = 2 * PI
            val phase = value % cycle
            return if (phase < 0) phase + cycle else phase
        }
    }
}
