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

package com.maxrave.data.mediaservice

import com.maxrave.domain.mediaservice.handler.MediaPlayerHandler
import com.maxrave.domain.mediaservice.player.OutputSwitcher
import com.maxrave.domain.mediaservice.player.RemoteOutputs
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

private val BACK_LIMIT = 5.seconds

/** Picks an output of this computer, for whoever asks. */
class OutputChoice(
    private val handler: MediaPlayerHandler,
    private val switcher: OutputSwitcher,
) {
    /** Null is the system's default. Music a receiver had plays here again when this is through; false when it does not. */
    suspend fun select(id: String?): Boolean =
        withContext(Dispatchers.Main) {
            // The pick would route a player here that is not the one playing. A receiver that is being left already is no
            // longer among the connected ones, but still has the music.
            val isAway = RemoteOutputs.active.value != null || RemoteOutputs.lanDevices.value.any { it.connected }
            coroutineScope {
                if (isAway) launch { switcher.disconnectLan() }
                handler.player.selectAudioOutput(id)
            }
            // The player takes it back a moment after the receiver let go.
            withTimeoutOrNull(BACK_LIMIT) { handler.castState.first { !it.isRemote } } != null
        }
}
