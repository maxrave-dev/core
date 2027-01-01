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

package com.maxrave.domain.mediaservice.player

import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlin.coroutines.CoroutineContext

/** Progress from the reader's single decode, including a decode started by AutoMix. */
class WaveformProgress {
    private class Snapshot(
        val mediaId: String,
        val bars: FloatArray,
    )

    private val latest = MutableStateFlow<Snapshot?>(null)
    private val observers = MutableStateFlow<List<Observer>>(emptyList())

    suspend fun publish(
        mediaId: String,
        bars: FloatArray,
    ) {
        if (bars.isEmpty()) return
        val snapshot = Snapshot(mediaId, bars.copyOf())
        latest.value = snapshot
        // Delivery completes before decoding continues. A busy decoder cannot starve a separate
        // collector and then erase all its pending updates at EOF.
        observers.value.forEach { it.deliver(snapshot) }
    }

    fun clear(mediaId: String) {
        latest.update { if (it?.mediaId == mediaId) null else it }
    }

    suspend fun <T> observe(
        mediaId: String,
        onProgress: (FloatArray) -> Unit,
        read: suspend () -> T,
    ): T {
        val context = currentCoroutineContext()
        context.ensureActive()
        val observer = Observer(mediaId, context, onProgress)
        observers.update { it + observer }
        try {
            latest.value?.let { observer.deliver(it) }
            return read()
        } finally {
            withContext(NonCancellable) {
                observer.close()
                observers.update { it - observer }
            }
        }
    }

    private class Observer(
        private val mediaId: String,
        private val context: CoroutineContext,
        private val onProgress: (FloatArray) -> Unit,
    ) {
        private val lock = Mutex()
        private var active = true
        private var deliveredBars = 0

        suspend fun deliver(snapshot: Snapshot) =
            lock.withLock {
                if (active && context.isActive && snapshot.mediaId == mediaId && snapshot.bars.size >= deliveredBars) {
                    deliveredBars = snapshot.bars.size
                    onProgress(snapshot.bars)
                }
            }

        suspend fun close() =
            lock.withLock {
                // Wait for an in-flight callback before returning from observe.
                active = false
            }
    }
}
