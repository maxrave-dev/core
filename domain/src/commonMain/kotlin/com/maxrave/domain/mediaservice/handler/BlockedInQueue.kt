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

import com.maxrave.domain.data.model.blocked.BlockedContent
import com.maxrave.domain.utils.isEndlessQueueId

/** Removes upcoming blocked tracks and skips the playing one in a radio or mix. */
suspend fun MediaPlayerHandler.dropBlockedFromRadio(blocked: BlockedContent) {
    if (blocked.isEmpty) return
    val data = queueData.value?.data ?: return
    val radioId = data.playlistId ?: return
    if (!radioId.isEndlessQueueId()) return

    val rowIds = buildSet {
        for (track in data.upcoming) if (blocked.blocks(track)) add(track.rowId)
    }
    if (rowIds.isNotEmpty()) removeFromQueue(rowIds, canUndo = false)

    val current = queueData.value?.data?.takeIf { it.playlistId == radioId }?.playing
    if (current != null && blocked.blocks(current)) onPlayerEvent(PlayerEvent.Next)
}
