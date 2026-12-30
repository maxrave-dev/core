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

import com.maxrave.domain.data.model.mediaService.QueueSource
import com.maxrave.domain.data.model.mediaService.QueueSource.CONTEXT
import com.maxrave.domain.data.model.mediaService.QueueSource.QUEUED
import com.maxrave.domain.data.model.mediaService.QueueSource.RECOMMENDED
import com.maxrave.domain.data.player.GenericMediaItem
import com.maxrave.domain.mediaservice.player.QueueEdit
import com.maxrave.domain.mediaservice.player.QueueState
import kotlin.random.Random

/** Queue edits count from [QueueState.current] in play order, not from a playlist index. */
object QueueRules {
    fun add(
        rows: List<GenericMediaItem>,
        current: Int,
        added: List<GenericMediaItem>,
        next: Boolean,
        source: QueueSource = QUEUED,
    ): List<GenericMediaItem> {
        if (added.isEmpty()) return rows
        val at =
            when {
                // Only what the user queues goes in front of what they have queued.
                next && source == QUEUED -> current + 1
                next || source == QUEUED -> queuedEnd(rows, current)
                else -> recommendedStart(rows, current)
            }
        return buildList(rows.size + added.size) {
            addAll(rows.subList(0, at))
            for (row in added) add(row.withSource(source))
            addAll(rows.subList(at, rows.size))
        }
    }

    fun remove(
        rows: List<GenericMediaItem>,
        current: Int,
        ids: Set<Long>,
        busy: Set<Long> = emptySet(),
        all: Boolean = false,
    ): List<GenericMediaItem>? {
        if (ids.isEmpty()) return null
        if (all) {
            val removable = (current + 1 until rows.size).count {
                val id = rows[it].rowId
                id in ids && id !in busy
            }
            if (removable != ids.size) return null
        }
        return without(rows) { index, row -> index > current && row.rowId in ids && row.rowId !in busy }
    }

    fun clearQueued(
        rows: List<GenericMediaItem>,
        current: Int,
        busy: Set<Long> = emptySet(),
    ): List<GenericMediaItem>? =
        without(rows) { index, row -> index > current && row.queueSource == QUEUED && row.rowId !in busy }

    fun moveUp(
        rows: List<GenericMediaItem>,
        current: Int,
        ids: Set<Long>,
    ): List<GenericMediaItem>? {
        val upcoming = rows.subList(current + 1, rows.size)
        val moved = upcoming.filter { it.rowId in ids }
        if (moved.isEmpty()) return null
        return buildList(rows.size) {
            addAll(rows.subList(0, current + 1))
            for (row in moved) add(row.withSource(QUEUED))
            for (row in upcoming) if (row.rowId !in ids) add(row)
        }
    }

    fun moveAfter(
        rows: List<GenericMediaItem>,
        current: Int,
        id: Long,
        after: Long,
    ): List<GenericMediaItem>? {
        val from = rows.indexOfRow(id)
        if (from <= current || id == after) return null
        val rest = rows.toMutableList()
        val row = rest.removeAt(from)
        val anchor = rest.indexOfRow(after)
        if (anchor < current) return null
        val at = anchor + 1
        val divider = recommendedStart(rest, current)
        val recommended = row.queueSource == RECOMMENDED
        if (if (recommended) at < divider else at > divider) return null
        val moved = when {
            recommended -> row
            rest.subList(current + 1, at).any { it.queueSource == CONTEXT } -> row.withSource(CONTEXT)
            rest.subList(at, rest.size).any { it.queueSource == QUEUED } -> row.withSource(QUEUED)
            else -> row
        }
        if (from == at && moved.queueSource == row.queueSource) return null
        rest.add(at, moved)
        return rest
    }

    fun play(
        rows: List<GenericMediaItem>,
        current: Int,
        id: Long,
    ): QueueEdit? {
        val target = rows.indexOfRow(id)
        if (target < 0) return null
        if (target == current) return QueueEdit(rows)
        val leavesQueued = rows.getOrNull(current)?.queueSource == QUEUED
        if (rows[target].queueSource == QUEUED) {
            val kept = without(rows) { index, row ->
                (index == current && leavesQueued) || (index > current && index < target && row.queueSource == QUEUED)
            } ?: rows
            return QueueEdit(grouped(kept, kept.indexOfRow(id)))
        }
        val waiting = rows.subList(current + 1, rows.size).filter { it.queueSource == QUEUED }
        val kept = without(rows) { index, row ->
            (index == current && leavesQueued) || (index > current && row.queueSource == QUEUED)
        } ?: rows
        val at = kept.indexOfRow(id) + 1
        val reordered = if (waiting.isEmpty()) {
            kept
        } else {
            buildList(kept.size + waiting.size) {
                addAll(kept.subList(0, at))
                addAll(waiting)
                addAll(kept.subList(at, kept.size))
            }
        }
        return QueueEdit(grouped(reordered, at - 1))
    }

    fun settle(
        rows: List<GenericMediaItem>,
        current: Int,
        left: Set<Long>,
    ): QueueEdit? {
        if (current < 0) return null
        val kept = without(rows) { index, row ->
            index != current && row.queueSource == QUEUED && (index < current || row.rowId in left)
        }
        val ordered = if (kept == null) grouped(rows, current) else grouped(kept, kept.indexOfRow(rows[current].rowId))
        return if (ordered === rows) null else QueueEdit(ordered)
    }

    fun dropRecommended(
        rows: List<GenericMediaItem>,
        keep: Set<Long>,
    ): List<GenericMediaItem>? = without(rows) { _, row -> row.queueSource == RECOMMENDED && row.rowId !in keep }

    fun putBack(
        rows: List<GenericMediaItem>,
        current: Int,
        before: List<GenericMediaItem>,
        ids: Set<Long>,
    ): List<GenericMediaItem> {
        val restored = rows.toMutableList()
        for ((index, row) in before.withIndex()) {
            if (row.rowId !in ids || restored.indexOfRow(row.rowId) >= 0) continue
            val at = restoreSlot(restored, before, index)
            val slot = when (row.queueSource) {
                QUEUED -> at.coerceIn(current + 1, queuedEnd(restored, current))
                CONTEXT -> at.coerceIn(queuedEnd(restored, current), recommendedStart(restored, current))
                RECOMMENDED -> at.coerceAtLeast(recommendedStart(restored, current))
            }
            restored.add(slot, row)
        }
        return restored
    }

    fun backInto(
        playlist: List<GenericMediaItem>,
        before: List<GenericMediaItem>,
        ids: Set<Long>,
    ): List<GenericMediaItem> {
        val restored = playlist.toMutableList()
        for ((index, row) in before.withIndex()) {
            if (row.rowId in ids && restored.indexOfRow(row.rowId) < 0) {
                restored.add(restoreSlot(restored, before, index), row)
            }
        }
        return restored
    }

    fun landed(state: QueueState, front: Set<Long>): QueueEdit {
        fun leads(row: GenericMediaItem) = row.rowId in front && row.queueSource != QUEUED

        fun lead(rows: List<GenericMediaItem>): List<GenericMediaItem> {
            if (front.isEmpty()) return rows
            return buildList(rows.size) {
                for (row in rows) if (leads(row)) add(row)
                for (row in rows) if (!leads(row)) add(row)
            }
        }

        val current = state.rows[state.current]
        val begun = current.queueSource == RECOMMENDED || state.rows.any { it.queueSource == RECOMMENDED && it.rowId in front }
        val playlist = lead(state.playlist)
        if (state.isShuffled && !begun) return QueueEdit(state.rows, playlist)
        val rows = lead(state.rows)
        return QueueEdit(grouped(rows, rows.indexOfRow(current.rowId)), playlist)
    }

    class Placed(
        val playlist: List<GenericMediaItem>,
        val order: List<Int>,
        val current: Int,
    )

    fun place(
        playlist: List<GenericMediaItem>,
        edit: QueueEdit,
        currentRowId: Long,
        isShuffled: Boolean,
    ): Placed? {
        val rows = edit.rows
        val current = rows.indexOfRow(currentRowId)
        if (current < 0) return null
        if (!isShuffled) return Placed(rows, rows.indices.toList(), current)

        // Hang the queued run on the row it follows, not on one of its own.
        var base = current
        while (base >= 0 && rows[base].queueSource == QUEUED) base--
        if (base < 0) base = current
        val queued = rows.subList(base + 1, rows.size).filter { it.queueSource == QUEUED }
        val queuedIds = queued.mapTo(HashSet()) { it.rowId }
        val byId = rows.associateBy { it.rowId }
        val placed = ArrayList<GenericMediaItem>(rows.size)
        for (item in edit.playlist ?: playlist) {
            val updated = byId[item.rowId] ?: continue
            if (updated.rowId !in queuedIds && updated.queueSource != RECOMMENDED) placed.add(updated)
        }
        for (row in rows) if (row.queueSource == RECOMMENDED) placed.add(row)
        placed.addAll(placed.indexOfRow(rows[base].rowId) + 1, queued)
        // A row the playlist does not know: refuse the edit rather than lose the row.
        if (placed.size != rows.size) return null
        val positions = HashMap<Long, Int>(placed.size)
        placed.forEachIndexed { index, row -> positions[row.rowId] = index }
        return Placed(placed, rows.map { positions.getValue(it.rowId) }, positions.getValue(currentRowId))
    }

    fun shuffledOrder(
        playlist: List<GenericMediaItem>,
        leading: List<Int>,
        random: Random = Random.Default,
    ): List<Int> {
        val last = leading.lastOrNull()
        if (last != null && ((0..last).any { playlist[it].queueSource == RECOMMENDED } || leading.any { playlist[it].queueSource == RECOMMENDED })) {
            return playlist.indices.toList()
        }
        val context = ArrayList<Int>()
        val recommended = ArrayList<Int>()
        return buildList(playlist.size) {
            addAll(leading)
            for (index in playlist.indices) {
                if (index in leading) continue
                when (playlist[index].queueSource) {
                    QUEUED -> add(index)
                    CONTEXT -> context.add(index)
                    RECOMMENDED -> recommended.add(index)
                }
            }
            context.shuffle(random)
            addAll(context)
            addAll(recommended)
        }
    }

    fun reshuffled(state: QueueState, random: Random = Random.Default): QueueEdit? {
        if (!state.isShuffled) return null
        val rows = state.rows
        val start = queuedEnd(rows, state.current)
        val end = recommendedStart(rows, state.current)
        if (end - start < 2) return QueueEdit(rows)
        val shuffled = rows.toMutableList()
        shuffled.subList(start, end).shuffle(random)
        return QueueEdit(shuffled)
    }

    fun appendSlot(
        rows: List<GenericMediaItem>,
        current: Int,
        item: GenericMediaItem,
        random: Random = Random.Default,
    ): Int = when (item.queueSource) {
        QUEUED -> queuedEnd(rows, current)
        CONTEXT -> random.nextInt(queuedEnd(rows, current), recommendedStart(rows, current) + 1)
        RECOMMENDED -> rows.size
    }

    fun grouped(rows: List<GenericMediaItem>, current: Int): List<GenericMediaItem> {
        val start = current + 1
        for (index in start + 1 until rows.size) {
            if (rows[index - 1].queueSource.ordinal > rows[index].queueSource.ordinal) {
                return buildList(rows.size) {
                    addAll(rows.subList(0, start))
                    for (source in QueueSource.entries) {
                        for (i in start until rows.size) if (rows[i].queueSource == source) add(rows[i])
                    }
                }
            }
        }
        return rows
    }

    private fun queuedEnd(rows: List<GenericMediaItem>, current: Int): Int {
        var index = current + 1
        while (index < rows.size && rows[index].queueSource == QUEUED) index++
        return index
    }

    private fun recommendedStart(rows: List<GenericMediaItem>, current: Int): Int {
        var index = current + 1
        while (index < rows.size && rows[index].queueSource != RECOMMENDED) index++
        return index
    }

    private fun restoreSlot(rows: List<GenericMediaItem>, before: List<GenericMediaItem>, index: Int): Int {
        for (previous in index - 1 downTo 0) {
            val at = rows.indexOfRow(before[previous].rowId)
            if (at >= 0) return at + 1
        }
        return 0
    }

    private fun List<GenericMediaItem>.indexOfRow(id: Long): Int = indexOfFirst { it.rowId == id }

    private inline fun without(
        rows: List<GenericMediaItem>,
        drop: (Int, GenericMediaItem) -> Boolean,
    ): List<GenericMediaItem>? {
        for (index in rows.indices) {
            if (!drop(index, rows[index])) continue
            val kept = ArrayList<GenericMediaItem>(rows.size - 1)
            kept.addAll(rows.subList(0, index))
            for (next in index + 1 until rows.size) if (!drop(next, rows[next])) kept.add(rows[next])
            return kept
        }
        return null
    }
}
