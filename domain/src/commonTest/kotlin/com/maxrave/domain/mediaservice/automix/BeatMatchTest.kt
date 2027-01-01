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
import kotlin.math.round
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Two tracks mixed on the beat: what the plan makes of their grids, and what holds them together while they play. */
class BeatMatchTest {
    private fun track(
        grid: BeatGrid?,
        musicEndMs: Long = 186_620,
        introEndMs: Long? = null,
        lastDropSecondHalfMs: Long? = null,
    ) = TrackStructure(
        bpm = 128.0,
        beatMs = 468.75,
        downbeatsMs = emptyList(),
        sections = emptyList(),
        firstSoundMs = 0,
        lastSoundMs = musicEndMs,
        musicEndMs = musicEndMs,
        introEndMs = introEndMs,
        lastDropSecondHalfMs = lastDropSecondHalfMs,
        grid = grid,
    )

    private fun grid(
        bpm: Double,
        barMs: Double = 14.0,
    ) = BeatGrid(60_000 / bpm, barMs)

    /** How far [ms] is from a beat of the grid. */
    private fun BeatGrid.off(ms: Double): Double = abs(ms - barMs - round((ms - barMs) / beatMs) * beatMs)

    // nHk1kT4GauQ into nMD7xYSgJGQ, as measured.
    private val house = track(grid(128.0, 16.0), lastDropSecondHalfMs = 170_660)
    private val faster = track(grid(140.0), introEndMs = 7_720)

    @Test
    fun `every beat of one falls on a beat of the other from bar line to bar line`() {
        val plan = assertNotNull(TransitionPlanner.plan(house, faster, 22_500, 1.1f, 128, 140))
        val match = assertNotNull(plan.beatMatch)

        assertEquals(1.09375, match.ratio, 1e-9)
        assertEquals(170_641L, plan.outgoingStartMs)
        assertEquals(14L, plan.incomingStartMs)
        for (beat in 0..48) {
            val outgoing = match.outgoingMs + beat * 468.75
            assertEquals(0.0, faster.grid!!.off(match.incomingAt(outgoing)), 1e-6)
        }
        // Each at its own tempo while it is the one that is heard.
        assertEquals(1f, match.outgoingSpeed(0f))
        assertEquals(1f, match.incomingSpeed(match.outgoingSpeed(1f)), 1e-6f)
    }

    @Test
    fun `the first half of the last drop is still heard to its end`() {
        // The bar line before the second half is the closer one, but lies in the first half.
        val plan = assertNotNull(TransitionPlanner.plan(house.copy(lastDropSecondHalfMs = 171_400), faster, 22_500, 1f))
        assertEquals(172_516L, plan.outgoingStartMs)
    }

    @Test
    fun `an intro longer than the fade still ends with it, to the bar`() {
        val plan = assertNotNull(TransitionPlanner.plan(house, track(grid(140.0), introEndMs = 41_157), 22_500, 1f))
        val end = assertNotNull(plan.beatMatch).incomingAt(plan.outgoingEndMs.toDouble())
        assertTrue(abs(end - 41_157) <= 2 * 60_000 / 140.0 + 1, "ends at $end")
    }

    @Test
    fun `twice the tempo is the same beat`() {
        val half = track(grid(100.0))
        val double = track(grid(196.0))
        for ((from, to) in listOf(half to double, double to half)) {
            val match = assertNotNull(assertNotNull(TransitionPlanner.plan(from, to, 20_000, 1f)).beatMatch)
            assertTrue(abs(match.ratio - 1) < 0.03, "ratio ${match.ratio}")
            // Of the two the slower one's beats are met by the other's.
            val slower = if (from === half) from else to
            for (beat in 0..20) {
                val outgoing = match.outgoingMs + beat * from.grid!!.beatMs * if (slower === from) 1 else 2
                assertEquals(0.0, to.grid!!.off(match.incomingAt(outgoing)), 1e-6)
            }
            assertEquals(minOf(to.grid!!.beatMs, from.grid!!.beatMs / match.ratio), match.beatMs)
        }
    }

    @Test
    fun `without two even beats close enough the fade is the one there was`() {
        val old = TransitionPlanner.plan(house.copy(grid = null), faster.copy(grid = null), 22_500, 1.06f)
        assertNull(old?.beatMatch)
        assertEquals(old, TransitionPlanner.plan(house, faster.copy(grid = null), 22_500, 1.06f))
        // More than a tenth apart.
        assertEquals(old, TransitionPlanner.plan(house, faster.copy(grid = grid(150.0)), 22_500, 1.06f))
        // TTxsTbR3IOg was measured at 160 and looked up at 107: one of the two is wrong.
        assertEquals(old, TransitionPlanner.plan(house, faster, 22_500, 1.06f, 128, 107))
        assertNotNull(TransitionPlanner.plan(house, faster, 22_500, 1.06f, 64, 280)?.beatMatch)
    }

    @Test
    fun `a late start brings the incoming track in as much later, at the tempo it is played at`() {
        val plan = assertNotNull(TransitionPlanner.plan(house, faster, 22_500, 1f))
        val late = assertNotNull(plan.startingAt(plan.outgoingStartMs + 875))
        assertEquals(14L + 800, late.incomingStartMs)
        // 875 ms of the track are gone in less, as it is played faster and faster.
        assertEquals(22_500L - 836, late.durationMs)
        assertEquals(plan.beatMatch, late.beatMatch)
    }

    /** Plays both the way the adapters do, the incoming one [lateMs] after it was told to, and answers how far off the beat it ends. */
    private fun play(
        lateMs: Double,
        stepMs: Int = 450,
    ): Pair<Double, Double> {
        val match = assertNotNull(assertNotNull(TransitionPlanner.plan(house, faster, 22_500, 1f)).beatMatch)
        val lock = BeatLock(match)
        var outgoing = match.outgoingMs
        var incoming = match.incomingMs
        var outgoingSpeed = match.outgoingSpeed(0f)
        var incomingSpeed = match.incomingSpeed(outgoingSpeed)
        for (ms in 0 until 22_500) {
            if (ms % stepMs == 0) {
                outgoingSpeed = match.outgoingSpeed(ms / 22_500f)
                val correction = if (ms >= BeatLock.ASKED_AFTER_MS) lock.correction(outgoing, incoming) else 1f
                incomingSpeed = match.incomingSpeed(outgoingSpeed) * correction
            }
            outgoing += outgoingSpeed
            if (ms >= lateMs) incoming += incomingSpeed
        }
        return faster.grid!!.off(match.incomingAt(outgoing) - incoming + faster.grid!!.barMs) to assertNotNull(lock.firstBehindMs)
    }

    @Test
    fun `a player that starts late is brought onto the beat`() {
        for (late in listOf(0.0, 40.0, 130.0, 210.0, 600.0, 2_000.0)) {
            val (off, first) = play(late)
            assertTrue(off <= 10, "$late ms late ends $off ms off the beat")
            assertTrue(abs(first - late / 1.09375) < 40, "$late ms late was seen as $first")
        }
    }

    @Test
    fun `nothing is corrected once the outgoing track is over`() {
        // The fade can run past its end, and the incoming track must not be braked to wait for it.
        val match = assertNotNull(assertNotNull(TransitionPlanner.plan(house, faster, 22_500, 1f)).beatMatch)
        val lock = BeatLock(match)
        for (step in 1..40) {
            val outgoing = match.outgoingMs + 450 * minOf(step, 20)
            val correction = lock.correction(outgoing, match.incomingMs + 450 * step / match.ratio)
            assertEquals(1f, correction, "step $step")
        }
        // Nor when they are asked every 20 ms, as in a fade of one second.
        val often = BeatLock(match)
        for (step in 1..100) {
            val outgoing = match.outgoingMs + 400 + 20 * minOf(step, 20)
            val correction = often.correction(outgoing, match.incomingMs + (400 + 20 * step) / match.ratio)
            assertEquals(1f, correction, "short step $step")
        }
        // Heard again after a pause it is brought onto the beat that is closest then.
        val outgoing = match.outgoingMs + 450 * 20
        lock.correction(outgoing + 450, match.incomingMs + 450 * 41 / match.ratio)
        assertTrue(abs(lock.correction(outgoing + 900, match.incomingMs + 450 * 42 / match.ratio) - 1) <= 0.1f)
        assertTrue(abs(lock.behindMs) <= match.beatMs / 2)
    }
}
