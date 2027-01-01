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

package com.maxrave.domain.mediaservice.handler

import com.maxrave.domain.data.model.browse.album.Track
import com.maxrave.domain.data.model.mediaService.QueueSource
import com.maxrave.domain.data.player.GenericMediaItem
import com.maxrave.domain.data.player.GenericMediaMetadata
import com.maxrave.domain.mediaservice.player.QueueEdit
import com.maxrave.domain.mediaservice.player.QueueState
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class QueueRulesTest {
    @Test
    fun `add puts songs behind the ones already queued and Play next in front`() {
        val state = queue("C1 C2 *Q3 Q4 C5 | R6")
        val added = queue("C7 C8").rows
        assertEquals("C1 C2 *Q3 Q4 Q7 Q8 C5 | R6", text(QueueRules.add(state.rows, state.current, added, next = false), 2))
        assertEquals("C1 C2 *Q3 Q7 Q8 Q4 C5 | R6", text(QueueRules.add(state.rows, state.current, added, next = true), 2))
        assertEquals("C1 C2 *Q3 Q4 C5 C7 C8 | R6", text(QueueRules.add(state.rows, state.current, added, next = false, QueueSource.CONTEXT), 2))
        assertEquals("C1 C2 *Q3 Q4 C7 C8 C5 | R6", text(QueueRules.add(state.rows, state.current, added, next = true, QueueSource.CONTEXT), 2))
    }

    @Test
    fun `songs that are a part of the playlist go in while it is shuffled`() {
        val state = queue("*C2 C1 | R3")
        val playlist = queue("C1 *C2 | R3").rows
        val added = queue("C4").rows
        val rows = QueueRules.add(state.rows, state.current, added, next = false, QueueSource.CONTEXT)
        assertNull(QueueRules.place(playlist, QueueEdit(rows), 2L, isShuffled = true))
        val placed = assertNotNull(QueueRules.place(playlist, QueueEdit(rows, playlist + added), 2L, isShuffled = true))
        assertEquals("C1 *C2 C4 | R3", text(placed.playlist, placed.current))
        assertEquals(listOf(1, 0, 2, 3), placed.order)
    }

    @Test
    fun `a playlist song dropped above a queued one becomes queued`() {
        val state = queue("*C1 Q2 Q3 C4 | R5")
        assertEquals("*C1 Q2 Q4 Q3 | R5", text(assertNotNull(QueueRules.moveAfter(state.rows, state.current, 4L, 2L)), 0))
    }

    @Test
    fun `a queued song dropped among the playlist stops being queued`() {
        val state = queue("*C1 Q2 Q3 C4 C5 | R6")
        assertEquals("*C1 Q3 C4 C2 C5 | R6", text(assertNotNull(QueueRules.moveAfter(state.rows, state.current, 2L, 4L)), 0))
    }

    @Test
    fun `a drop across the divider is refused both ways`() {
        val state = queue("C1 *C2 Q3 C4 | R5 R6")
        assertNull(QueueRules.moveAfter(state.rows, state.current, 4L, 5L))
        assertNull(QueueRules.moveAfter(state.rows, state.current, 6L, 3L))
        assertNull(QueueRules.moveAfter(state.rows, state.current, 3L, 1L))
        assertNull(QueueRules.moveAfter(state.rows, state.current, 4L, 99L))
        assertEquals("C1 *C2 Q3 C4 | R6 R5", text(assertNotNull(QueueRules.moveAfter(state.rows, state.current, 6L, 4L)), 1))
    }

    @Test
    fun `tapping a far playlist song keeps the queued ones and skips the rest`() {
        val state = queue("C1 *C2 Q3 Q4 C5 C6 C7 | R8")
        assertEquals("C1 C2 C5 C6 *C7 Q3 Q4 | R8", text(assertNotNull(QueueRules.play(state.rows, state.current, 7L)).rows, 4))
        assertNull(QueueRules.play(state.rows, state.current, 99L))
    }

    @Test
    fun `a swipe back does not offer the queued song a fade is leaving`() {
        val data = QueueData.Data(listTracks = queue("C1 Q2 *C3 Q4 C5").rows.mapNotNull { it.track }, playingRowId = 3L)
        assertEquals(listOf(1L, 3L, 4L, 5L), data.reachable.map { it.rowId })
    }

    @Test
    fun `tapping a queued song drops the ones above it`() {
        val state = queue("C1 *Q2 Q3 Q4 Q5 C6 | R7")
        assertEquals("C1 *Q4 Q5 C6 | R7", text(assertNotNull(QueueRules.play(state.rows, state.current, 4L)).rows, 1))
    }

    @Test
    fun `a played queued song is gone after next previous and wrap-around`() {
        val rows = queue("C1 Q2 C3").rows
        assertEquals("C1 *C3", text(assertNotNull(QueueRules.settle(rows, 2, setOf(2L))).rows, 1))
        assertEquals("*C1 C3", text(assertNotNull(QueueRules.settle(rows, 0, setOf(2L))).rows, 0))
        val wrapped = queue("C1 C2 Q3").rows
        assertEquals("*C1 C2", text(assertNotNull(QueueRules.settle(wrapped, 0, setOf(3L))).rows, 0))
        assertNull(QueueRules.settle(wrapped, 2, setOf(3L)))
        assertNull(QueueRules.settle(wrapped, -1, setOf(3L)))
    }

    @Test
    fun `going back keeps the queued ones next`() {
        val state = queue("C1 *C2 Q3 Q4 C5 | R6")
        assertEquals("*C1 Q3 Q4 C2 C5 | R6", text(assertNotNull(QueueRules.play(state.rows, state.current, 1L)).rows, 0))
    }

    @Test
    fun `move up turns any row into a queued one`() {
        val state = queue("*C1 Q2 C3 C4 | R5 R6")
        assertEquals("*C1 Q4 Q6 Q2 C3 | R5", text(assertNotNull(QueueRules.moveUp(state.rows, state.current, setOf(6L, 4L, 1L))), 0))
    }

    @Test
    fun `clear takes only queued rows`() {
        val state = queue("C1 *Q2 Q3 Q4 C5 | R6")
        assertEquals("C1 *Q2 C5 | R6", text(assertNotNull(QueueRules.clearQueued(state.rows, state.current)), 1))
        assertNull(QueueRules.remove(state.rows, state.current, setOf(1L, 2L)))
    }

    @Test
    fun `atomic removal takes every requested upcoming row regardless of its mark`() {
        val state = queue("C1 *C2 Q3 C4 | R5 R6")
        val rows = QueueRules.remove(state.rows, state.current, setOf(3L, 4L, 5L), all = true)
        assertEquals("C1 *C2 | R6", text(assertNotNull(rows), state.current))
    }

    @Test
    fun `atomic removal leaves every row alone when any requested row is gone or unavailable`() {
        val state = queue("C1 *C2 Q3 C4 | R5")
        for (unavailable in listOf(1L, 2L, 4L, 99L)) {
            assertNull(QueueRules.remove(state.rows, state.current, setOf(3L, unavailable), busy = setOf(4L), all = true))
        }
        assertNull(QueueRules.remove(state.rows, state.current, emptySet(), all = true))
    }

    @Test
    fun `ordinary removal still takes the available rows of a stale batch`() {
        val state = queue("C1 *C2 Q3 C4 | R5")
        val rows = QueueRules.remove(state.rows, state.current, setOf(1L, 2L, 3L, 4L, 99L), busy = setOf(4L))
        assertEquals("C1 *C2 C4 | R5", text(assertNotNull(rows), state.current))
    }

    @Test
    fun `undo puts rows back where they were after a track change too`() {
        val before = queue("*C1 Q2 C3 C4 | R5 R6")
        val removed = setOf(2L, 4L, 5L)
        val rows = assertNotNull(QueueRules.remove(before.rows, before.current, removed))
        assertEquals("*C1 Q2 C3 C4 | R5 R6", text(QueueRules.putBack(rows, 0, before.rows, removed), 0))
        assertEquals("C1 *C3 Q2 C4 | R5 R6", text(QueueRules.putBack(rows, 1, before.rows, removed), 1))
        assertEquals("C1 C3 *R6 Q2 C4 | R5", text(QueueRules.putBack(rows, 2, before.rows, removed), 2))
    }

    @Test
    fun `undo keeps the playlist order under shuffle`() {
        val before = queue("*C1 C4 C2 C3")
        val playlist = queue("*C1 C2 C3 C4").rows
        val gone = setOf(2L)
        val kept = QueueEdit(
            assertNotNull(QueueRules.remove(before.rows, before.current, gone)),
            queue("*C1 C3 C4").rows,
        )
        val edit = QueueEdit(
            QueueRules.putBack(kept.rows, 0, before.rows, gone),
            QueueRules.backInto(assertNotNull(kept.playlist), playlist, gone),
        )
        val placed = assertNotNull(QueueRules.place(playlist, edit, 1L, isShuffled = true))
        assertEquals("*C1 C2 C3 C4", text(placed.playlist, placed.current))
        assertEquals("*C1 C4 C2 C3", text(placed.order.map { placed.playlist[it] }, 0))
    }

    @Test
    fun `undo after shuffle was switched off follows the playlist`() {
        val before = queue("*C1 C4 C2 C3")
        val playlist = queue("*C1 C2 C3 C4").rows
        val gone = setOf(2L)
        val kept = assertNotNull(QueueRules.remove(before.rows, before.current, gone))
        val placed = assertNotNull(QueueRules.place(playlist, QueueEdit(kept), 1L, isShuffled = true))
        assertEquals("*C1 C2 C3 C4", text(QueueRules.putBack(placed.playlist, placed.current, playlist, gone), placed.current))
    }

    @Test
    fun `shuffle moves only the playlist`() {
        val state = queue("C1 *C2 Q3 Q4 C5 C6 | R7 R8", shuffled = true)
        val order = QueueRules.shuffledOrder(state.playlist, listOf(1), Random(4)).map { state.playlist[it].rowId }
        assertEquals(listOf(2L, 3L, 4L), order.take(3))
        assertEquals(setOf(1L, 5L, 6L), order.subList(3, 6).toSet())
        assertEquals(listOf(7L, 8L), order.takeLast(2))
        val rows = assertNotNull(QueueRules.reshuffled(state, Random(4))).rows
        assertEquals(listOf(1L, 2L, 3L, 4L), rows.take(4).map { it.rowId })
        assertEquals(setOf(5L, 6L), rows.subList(4, 6).map { it.rowId }.toSet())
        assertEquals(listOf(7L, 8L), rows.takeLast(2).map { it.rowId })
        assertNull(QueueRules.reshuffled(queue("*C1 C2 C3"), Random(4)))
    }

    @Test
    fun `shuffle changes nothing once the recommended songs play`() {
        val rows = queue("C1 C2 R3 *R4 Q5 | R6").rows
        assertEquals(rows.indices.toList(), QueueRules.shuffledOrder(rows, listOf(3), Random(4)))
        assertEquals(rows.indices.toList(), QueueRules.shuffledOrder(rows, listOf(3, 1), Random(4)))
        val returning = queue("C1 R2 *Q3 Q4 | R5").rows
        assertEquals(returning.indices.toList(), QueueRules.shuffledOrder(returning, listOf(2), Random(4)))
    }

    @Test
    fun `switching shuffle off keeps the queued ones next and the removed ones gone`() {
        val state = queue("*C3 Q4 C2 C1 | R5", playlist = queue("C1 C2 *C3 Q4 | R5").rows, shuffled = true)
        val rows = assertNotNull(QueueRules.remove(state.rows, state.current, setOf(2L)))
        val placed = assertNotNull(QueueRules.place(state.playlist, QueueEdit(rows), 3L, isShuffled = true))
        assertEquals("C1 *C3 Q4 | R5", text(placed.playlist, placed.current))
    }

    @Test
    fun `the same song twice keeps two rows and two marks`() {
        val original = item(1L, QueueSource.CONTEXT)
        val copy = item(2L, QueueSource.CONTEXT, song = original.mediaId)
        val rows = QueueRules.add(listOf(original), 0, listOf(copy), next = false)
        assertEquals("*C1 Q2", text(rows, 0))
        assertEquals(rows[0].mediaId, rows[1].mediaId)
        assertEquals(listOf(1L, 2L), rows.map { it.track?.rowId })
        assertEquals(listOf(QueueSource.CONTEXT, QueueSource.QUEUED), rows.map { it.track?.queueSource })
        assertEquals(listOf(original), QueueRules.remove(rows, 0, setOf(2L)))
    }

    @Test
    fun `an edit that loses the playing row is refused`() {
        val state = queue("*C1 C2 C3")
        val edit = QueueEdit(state.rows.drop(1))
        assertNull(QueueRules.place(state.playlist, edit, 1L, isShuffled = false))
        assertNull(QueueRules.place(state.playlist, edit, 1L, isShuffled = true))
    }

    @Test
    fun `a queue that lands keeps what was queued next whatever plays by then`() {
        val front = setOf(1L, 2L, 4L)
        val started = queue("*C3 Q4 C1 C2 C5 | R6")
        val queued = queue("C3 *Q4 C1 C2 C5 | R6")
        val loaded = queue("C3 *C5 Q4 C1 C2 | R6")
        assertEquals("C1 C2 *C3 Q4 C5 | R6", text(QueueRules.landed(started, front).rows, 2))
        assertEquals("C1 C2 C3 *Q4 C5 | R6", text(QueueRules.landed(queued, front).rows, 3))
        assertEquals("C1 C2 C3 *C5 Q4 | R6", text(QueueRules.landed(loaded, front).rows, 3))
        val shuffled = queue("*C3 Q4 C1 C2 C5 | R6", shuffled = true)
        val edit = QueueRules.landed(shuffled, front)
        assertEquals("*C3 Q4 C1 C2 C5 | R6", text(edit.rows, 0))
        assertEquals("C1 C2 *C3 Q4 C5 | R6", text(assertNotNull(edit.playlist), 2))
    }

    @Test
    fun `a queue restored in the middle of its recommended songs goes on with the next one`() {
        val state = queue("*R3 C1 R2 R4")
        assertEquals("C1 R2 *R3 | R4", text(QueueRules.landed(state, setOf(1L, 2L)).rows, 2))
    }

    @Test
    fun `a queue restored among its recommended songs with shuffle on goes on with the queued song and the next recommended one`() {
        val state = queue("*R3 Q5 C1 R2 R4", shuffled = true)
        val edit = QueueRules.landed(state, setOf(1L, 2L))
        val placed = assertNotNull(QueueRules.place(state.playlist, edit, 3L, isShuffled = true))
        assertEquals("C1 R2 *R3 Q5 | R4", text(placed.order.map { placed.playlist[it] }, 2))

        val queued = queue("*Q5 Q6 R4 C1 R2 R3", playlist = queue("*Q5 Q6 C1 R2 R3 R4").rows, shuffled = true)
        val landed = QueueRules.landed(queued, setOf(1L, 2L, 3L))
        assertEquals("C1 R2 R3 *Q5 Q6 | R4", text(landed.rows, 3))
    }

    @Test
    fun `moving a recommended song under shuffle holds once shuffle is off`() {
        val state = queue("*C2 C1 | R3 R4 R5", playlist = queue("C1 *C2 | R3 R4 R5").rows, shuffled = true)
        val rows = assertNotNull(QueueRules.moveAfter(state.rows, state.current, 5L, 1L))
        val placed = assertNotNull(QueueRules.place(state.playlist, QueueEdit(rows), 2L, isShuffled = true))
        assertEquals("C1 *C2 | R5 R3 R4", text(placed.playlist, placed.current))
    }

    @Test
    fun `recommended songs already played go too when they are switched off`() {
        val state = queue("C1 R2 *R3 Q4 | R5 R6")
        val rows = assertNotNull(QueueRules.dropRecommended(state.rows, setOf(3L, 5L)))
        assertEquals("C1 *R3 Q4 | R5", text(rows, 1))
    }

    @Test
    fun `queued songs stay next when shuffle goes off while a fade has picked the first of them`() {
        val state = queue("C1 R2 *Q3 | R5", shuffled = true)
        val rows = QueueRules.add(state.rows, state.current, queue("C4").rows, next = false)
        val placed = assertNotNull(QueueRules.place(state.playlist, QueueEdit(rows), 3L, isShuffled = true))
        assertEquals("C1 *R2 Q3 Q4 | R5", text(placed.playlist, placed.current - 1))
        assertEquals("C1 R2 *Q3 Q4 | R5", text(placed.playlist, placed.current))
    }

    @Test
    fun `shuffle appends into the matching part of the upcoming queue`() {
        val state = queue("C1 *C2 Q3 | R4")
        val random = Random(7)
        assertEquals(3, QueueRules.appendSlot(state.rows, state.current, item(5L, QueueSource.QUEUED), random))
        assertEquals(3, QueueRules.appendSlot(state.rows, state.current, item(5L, QueueSource.CONTEXT), random))
        assertEquals(4, QueueRules.appendSlot(state.rows, state.current, item(5L, QueueSource.RECOMMENDED), random))
    }

    @Test
    fun `mixed edits preserve the queue invariants`() {
        repeat(2_000) { seed ->
            val random = Random(seed)
            val player = RulePlayer(random)
            repeat(60) { step ->
                val state = player.state()
                val upcoming = state.rows.drop(state.current + 1)
                val row = upcoming.randomOrNull(random)
                when (random.nextInt(17)) {
                    0, 1 -> player.edit(QueueEdit(QueueRules.add(state.rows, state.current, List(random.nextInt(1, 4)) { player.newItem() }, random.nextBoolean())))
                    2 -> player.remove(row?.let { QueueRules.remove(state.rows, state.current, setOf(it.rowId)) })
                    3 -> player.remove(QueueRules.clearQueued(state.rows, state.current))
                    4 -> player.undo()
                    5 -> row?.let {
                        val ids = setOf(it.rowId, upcoming.last().rowId)
                        player.edit(QueueRules.moveUp(state.rows, state.current, ids)?.let { rows -> QueueEdit(rows) })
                    }
                    6 -> row?.let {
                        val after = state.rows[random.nextInt(state.current, state.rows.size)].rowId
                        player.edit(QueueRules.moveAfter(state.rows, state.current, it.rowId, after)?.let { rows -> QueueEdit(rows) })
                    }
                    7 -> player.toggleShuffle()
                    8 -> player.edit(QueueRules.reshuffled(state, random))
                    9 -> player.step(1)
                    10 -> player.step(-1)
                    11 -> player.tap(state.rows.random(random).rowId)
                    12 -> player.pick()
                    13 -> if (random.nextBoolean()) player.startFade() else player.endFade()
                    14 -> if (player.recommended) player.append(player.newItem(QueueSource.RECOMMENDED))
                    15 -> player.toggleRecommended()
                    16 -> player.startQueue()
                }
                player.checkInvariants("seed=$seed step=$step")
            }
        }
    }

    private class RulePlayer(private val random: Random) {
        private var playlist = listOf(item(1L, QueueSource.CONTEXT))
        private var order = listOf(0)
        private var current = 0
        private var shuffled = false
        private var nextId = 2L
        private var picked: Long? = null
        private var leaving: GenericMediaItem? = null
        private var undo: Removal? = null
        private val removed = mutableSetOf<Long>()
        private val consumed = mutableSetOf<Long>()
        var recommended = true
            private set

        private val playing: GenericMediaItem get() = playlist[current]

        private class Removal(val rows: List<GenericMediaItem>, val playlist: List<GenericMediaItem>, val ids: Set<Long>)

        fun newItem(source: QueueSource = QueueSource.CONTEXT): GenericMediaItem = item(nextId++, source, random.nextInt(6).toString())

        fun state(): QueueState {
            val rows = order.map { playlist[it] }
            val anchor = rows.indexOfFirst { it.rowId == (picked ?: playing.rowId) }
            return QueueState(rows, anchor, setOfNotNull(playing.rowId, leaving?.rowId), playlist, shuffled)
        }

        fun edit(edit: QueueEdit?, play: Long? = null): Boolean {
            if (edit == null) return false
            val playingId = playing.rowId
            if (play == null && edit.rows.none { it.rowId == playingId }) return false
            val anchor = play ?: picked ?: playingId
            val placed = QueueRules.place(playlist, edit, anchor, shuffled) ?: return false
            playlist = placed.playlist
            order = placed.order
            current = if (play != null) placed.current else playlist.indexOfFirst { it.rowId == playingId }
            return true
        }

        fun remove(rows: List<GenericMediaItem>?) {
            if (rows == null) return
            val previous = state()
            if (!edit(QueueEdit(rows))) return
            val ids = previous.rows.map { it.rowId }.toSet() - rows.map { it.rowId }.toSet()
            undo = Removal(previous.rows, previous.playlist, ids)
            removed += ids
        }

        fun undo() {
            val saved = undo ?: return
            val state = state()
            val rows = QueueRules.putBack(state.rows, state.current, if (shuffled) saved.rows else saved.playlist, saved.ids)
            val ownOrder = QueueRules.backInto(playlist, saved.playlist, saved.ids)
            if (edit(QueueEdit(rows, ownOrder))) {
                removed -= saved.ids
                consumed -= saved.ids
                undo = null
            }
        }

        fun append(row: GenericMediaItem) {
            val state = state()
            val slot = if (shuffled) QueueRules.appendSlot(state.rows, state.current, row, random) else order.size
            order = order.toMutableList().apply { add(slot, playlist.size) }
            playlist = playlist + row
        }

        fun startQueue() {
            val previous = state()
            val carried = previous.rows.filter { it.queueSource == QueueSource.QUEUED && it.rowId !in previous.busy }
            val context = List(random.nextInt(1, 7)) { newItem() }
            val start = random.nextInt(context.size)
            playlist = listOf(context[start])
            order = listOf(0)
            current = 0
            picked = null
            leaving = null
            undo = null
            removed.clear()
            consumed.clear()
            if (carried.isNotEmpty()) edit(QueueEdit(QueueRules.add(playlist, 0, carried, next = false)))
            context.forEachIndexed { index, row -> if (index != start) append(row) }
            edit(QueueRules.landed(state(), context.take(start).map { it.rowId }.toSet()))
        }

        fun toggleShuffle() {
            shuffled = !shuffled
            val leading = listOfNotNull(leaving?.rowId, playing.rowId, picked)
                .distinct()
                .mapNotNull { id -> playlist.indexOfFirst { it.rowId == id }.takeIf { it >= 0 } }
            order = if (shuffled) QueueRules.shuffledOrder(playlist, leading, random) else playlist.indices.toList()
            if (leaving == null) settle()
        }

        fun step(offset: Int) {
            endFade()
            val index = (order.indexOf(current) + offset + order.size) % order.size
            val left = playing
            current = order[index]
            transition(left)
        }

        fun tap(id: Long) {
            endFade()
            val left = playing
            if (left.rowId == id) return
            val state = state()
            if (edit(QueueRules.play(state.rows, state.current, id), play = id)) {
                consumed.remove(id)
                transition(left)
            }
        }

        fun pick() {
            if (picked != null || leaving != null) return
            picked = order.getOrNull(order.indexOf(current) + 1)?.let { playlist[it].rowId }
        }

        fun startFade() {
            val target = picked ?: return
            leaving = playing
            picked = null
            current = playlist.indexOfFirst { it.rowId == target }
            transition(leaving)
        }

        fun endFade() {
            val left = leaving
            leaving = null
            picked = null
            settle(left)
            if (!recommended) dropRecommended()
        }

        private fun transition(left: GenericMediaItem?) {
            if (left != null && left.queueSource == QueueSource.QUEUED && left.rowId != playing.rowId) consumed += left.rowId
            if (leaving == null) settle(left)
            if (!recommended) dropRecommended()
        }

        private fun settle(left: GenericMediaItem? = null) {
            val state = state()
            edit(QueueRules.settle(state.rows, state.current, setOfNotNull(left?.rowId?.takeUnless { it == playing.rowId })))
        }

        fun toggleRecommended() {
            recommended = !recommended
            if (!recommended) dropRecommended()
        }

        private fun dropRecommended() {
            val state = state()
            undo?.let { saved ->
                val ids = saved.rows.filter { it.queueSource == QueueSource.RECOMMENDED }.map { it.rowId }.toSet()
                undo = Removal(saved.rows, saved.playlist, saved.ids - ids)
            }
            edit(QueueRules.dropRecommended(state.rows, setOfNotNull(playing.rowId, picked))?.let { QueueEdit(it) })
        }

        fun checkInvariants(at: String) {
            val state = state()
            val rows = state.rows
            val ids = rows.map { it.rowId }
            val anchor = rows[state.current].rowId
            val busy = if (picked != null) setOf(playing.rowId) else setOfNotNull(leaving?.rowId)
            val upcoming = rows.drop(state.current + 1).filterNot { it.rowId in busy }
            val sources = upcoming.map { it.queueSource.ordinal }
            assertEquals(playlist.indices.toList(), order.sorted(), at)
            assertEquals(ids.size, ids.toSet().size, at)
            assertEquals(sources.sorted(), sources, at)
            assertTrue(removed.none { it in ids }, at)
            assertTrue(playing.queueSource != QueueSource.QUEUED || playing.rowId !in consumed, at)
            if (picked == null && leaving == null) {
                assertTrue(rows.take(state.current).none { it.queueSource == QueueSource.QUEUED }, at)
                if (!recommended) assertTrue(rows.none { it.queueSource == QueueSource.RECOMMENDED && it.rowId != anchor }, at)
            }
            assertEquals(
                rows.filter { it.queueSource == QueueSource.RECOMMENDED }.map { it.rowId },
                playlist.filter { it.queueSource == QueueSource.RECOMMENDED }.map { it.rowId },
                at,
            )
            val queued = upcoming.takeWhile { it.queueSource == QueueSource.QUEUED }.map { it.rowId }
            val unshuffled = playlist.drop(playlist.indexOfFirst { it.rowId == anchor } + 1)
                .filter { it.queueSource == QueueSource.QUEUED && it.rowId !in busy }
                .map { it.rowId }
            assertEquals(queued, unshuffled.take(queued.size), at)
        }
    }

    companion object {
        private fun queue(
            text: String,
            playlist: List<GenericMediaItem>? = null,
            shuffled: Boolean = false,
        ): QueueState {
            var current = -1
            val rows = buildList {
                for (token in text.split(' ')) {
                    if (token.isEmpty() || token == "|") continue
                    if (token.startsWith('*')) current = size
                    val row = token.removePrefix("*")
                    val source = when (row.first()) {
                        'Q' -> QueueSource.QUEUED
                        'C' -> QueueSource.CONTEXT
                        'R' -> QueueSource.RECOMMENDED
                        else -> error("Unknown queue source: $row")
                    }
                    add(item(row.drop(1).toLong(), source))
                }
            }
            return QueueState(rows, current, setOfNotNull(rows.getOrNull(current)?.rowId), playlist ?: rows, shuffled)
        }

        private fun text(rows: List<GenericMediaItem>, current: Int): String = buildList {
            val divider = (current + 1..rows.lastIndex).firstOrNull { rows[it].queueSource == QueueSource.RECOMMENDED }
            rows.forEachIndexed { index, row ->
                if (index == divider) add("|")
                add("${if (index == current) "*" else ""}${row.queueSource.name.first()}${row.rowId}")
            }
        }.joinToString(" ")

        private fun item(id: Long, source: QueueSource, song: String = id.toString()): GenericMediaItem =
            GenericMediaItem(song, uri = null, metadata = GenericMediaMetadata.EMPTY, rowId = id).asRow(
                Track(
                    album = null,
                    artists = null,
                    duration = null,
                    durationSeconds = null,
                    isAvailable = true,
                    isExplicit = false,
                    likeStatus = null,
                    thumbnails = null,
                    title = song,
                    videoId = song,
                    videoType = null,
                    category = null,
                    feedbackTokens = null,
                    resultType = null,
                ),
                source,
            )
    }
}
