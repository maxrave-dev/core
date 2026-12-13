package com.maxrave.domain.mediaservice.handler

import com.maxrave.domain.data.model.blocked.BlockedContent
import com.maxrave.domain.data.model.browse.album.Track
import com.maxrave.domain.utils.isEndlessQueueId
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull

/** How long one removal may take to reach the player before the next one is sent anyway. */
private const val REMOVAL_TIMEOUT_MS = 1_000L

/**
 * Takes the tracks [blocked] covers out of the radio playing now: the ones still to come are removed,
 * and the one playing is left. A queue the user picked (a playlist, an album) is not touched.
 *
 * One at a time, waiting for the player: it removes later, on its own thread, and with shuffle on a
 * position is translated through an order the removal before it has changed. The queue is read again for
 * each, because the user can open another one, or the radio trim its history, during that wait.
 */
suspend fun MediaPlayerHandler.dropBlockedFromRadio(blocked: BlockedContent) {
    if (blocked.isEmpty) return
    val radioId = queueData.value?.data?.playlistId ?: return
    repeat(radioTracks(radioId)?.size ?: return) {
        val tracks = radioTracks(radioId) ?: return
        val current = currentOrderIndex()
        if (current < 0) return
        val position = (current + 1..tracks.lastIndex).firstOrNull { blocked.blocks(tracks[it]) }
        if (position == null) {
            if (tracks.getOrNull(current)?.let(blocked::blocks) == true) onPlayerEvent(PlayerEvent.Next)
            return
        }
        val count = player.mediaItemCount
        removeMediaItem(position)
        withTimeoutOrNull(REMOVAL_TIMEOUT_MS) { while (player.mediaItemCount >= count) delay(10) }
    }
}

/** The tracks of the queue while it is still the radio or mix [radioId]. */
private fun MediaPlayerHandler.radioTracks(radioId: String): List<Track>? =
    queueData.value
        ?.data
        ?.takeIf { it.playlistId == radioId && radioId.isEndlessQueueId() }
        ?.listTracks
