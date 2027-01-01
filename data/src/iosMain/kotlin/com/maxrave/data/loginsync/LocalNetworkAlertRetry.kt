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

package com.maxrave.data.loginsync

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeSource

private val LOCAL_NETWORK_ALERT_WINDOW = 15.seconds
private val LOCAL_NETWORK_RETRY_INTERVAL = 1500.milliseconds

/**
 * Runs the first contact with a computer (the one address its QR carries) again while it keeps
 * failing as unreachable, until [LOCAL_NETWORK_ALERT_WINDOW] after the first try started.
 *
 * iOS shows the Local Network alert on the first connection to a LAN address and may refuse that
 * very connection before the person answers it (TN3179: "add appropriate retry logic"), and nothing
 * runs the request again once they allow it. A computer that is really out of reach still fails, just
 * later. Over a VPN such as Tailscale no alert appears and the first try already gets through.
 *
 * The first try keeps the client's own timeouts, as before. Every retry is cut off at the end of the
 * window, which then rethrows the last unreachable error. Stopping a superseded attempt is the
 * caller's job: cancelling the calling coroutine ends the wait, the retry and the request.
 */
internal suspend fun <T> retryThroughLocalNetworkAlert(
    isUnreachable: (Throwable) -> Boolean,
    block: suspend () -> T,
): T {
    val start = TimeSource.Monotonic.markNow()
    var lastError: Throwable =
        try {
            return block()
        } catch (e: Throwable) {
            if (e is CancellationException || !isUnreachable(e)) throw e
            e
        }
    while (true) {
        if (LOCAL_NETWORK_ALERT_WINDOW - start.elapsedNow() <= LOCAL_NETWORK_RETRY_INTERVAL) throw lastError
        delay(LOCAL_NETWORK_RETRY_INTERVAL)
        val remaining = LOCAL_NETWORK_ALERT_WINDOW - start.elapsedNow()
        if (remaining <= Duration.ZERO) throw lastError
        val attempt =
            try {
                withTimeoutOrNull(remaining) { Attempt(block()) }
            } catch (e: Throwable) {
                if (e is CancellationException || !isUnreachable(e)) throw e
                lastError = e
                continue
            } ?: throw lastError
        return attempt.value
    }
}

private class Attempt<T>(
    val value: T,
)
