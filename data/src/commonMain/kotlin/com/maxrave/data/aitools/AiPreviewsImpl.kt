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

package com.maxrave.data.aitools

import com.maxrave.domain.data.model.aitools.AiCaller
import com.maxrave.domain.data.model.aitools.AiPreview
import com.maxrave.domain.data.model.aitools.AiPreviewAnswer
import com.maxrave.domain.manager.AiPreviews
import kotlin.time.Clock
import kotlin.time.Duration.Companion.seconds
import kotlin.time.ExperimentalTime
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withTimeoutOrNull

/** simpmusic-mcp gives up on a call after 58 s, and an answer after that would change something nobody is told of. */
private val OUTSIDE_LIMIT = 45.seconds

internal const val REFUSED = "The user looked at this change and said no. Nothing was changed. Do not try it again unless they ask for it"
private const val NOT_ANSWERED = "The user has not answered in SimpMusic, so nothing was changed"

@OptIn(ExperimentalTime::class)
internal class AiPreviewsImpl : AiPreviews {
    private class Waiting(
        val id: Long,
        val answer: CompletableDeferred<AiPreviewAnswer>,
    )

    private val _pending = MutableStateFlow<AiPreview?>(null)
    override val pending: StateFlow<AiPreview?> = _pending

    private val waiting = MutableStateFlow<Waiting?>(null)

    /** One at a time: the user answers what is on screen. */
    private val showing = Mutex()

    /** The window outlives the server it asks on Desktop, so not even the next run may use a number again. */
    private var lastId = Clock.System.now().toEpochMilliseconds()

    override fun answer(
        id: Long,
        answer: AiPreviewAnswer,
    ): Boolean = waiting.value?.takeIf { it.id == id }?.answer?.complete(answer) == true

    /** Shows [preview] and waits for the user, for the app's own agent as long as it takes. A no ends the call. */
    suspend fun ask(preview: AiPreview): AiPreviewAnswer {
        if (!showing.tryLock()) {
            val where = if (_pending.value?.from == AiCaller.AGENT) ", in the chat with SimpMusic's own agent" else ""
            fail("The user still has to answer another change$where. Try again when that one is answered")
        }
        try {
            lastId++
            val asked = Waiting(lastId, CompletableDeferred())
            waiting.value = asked
            _pending.value = preview.copy(id = asked.id)
            val answer =
                if (preview.from == AiCaller.AGENT) {
                    asked.answer.await()
                } else {
                    withTimeoutOrNull(OUTSIDE_LIMIT) {
                        _pending.awaitWindow()
                        asked.answer.await()
                    } ?: fail(NOT_ANSWERED)
                }
            if (!answer.accepted) fail(answer.said?.let { "The user wants it changed before it is made, and says: \"$it\". Nothing was changed yet" } ?: REFUSED)
            return answer
        } finally {
            _pending.value = null
            waiting.value = null
            showing.unlock()
        }
    }
}
