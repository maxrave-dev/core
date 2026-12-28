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

import com.maxrave.domain.data.model.browse.album.Track
import com.maxrave.domain.data.model.mediaService.QueueSource
import kotlin.random.Random

/**
 * Generic media item wrapper (no Media3 dependencies)
 */
data class GenericMediaItem(
    val mediaId: String,
    val uri: String?,
    val metadata: GenericMediaMetadata,
    val customCacheKey: String? = null,
    val rowId: Long = Random.nextLong(1, Long.MAX_VALUE),
    val track: Track? = null,
) {
    val queueSource: QueueSource get() = track?.queueSource ?: QueueSource.CONTEXT

    fun asRow(
        track: Track,
        source: QueueSource,
        rowId: Long = this.rowId,
    ): GenericMediaItem = copy(rowId = rowId, track = track.copy(queueSource = source, rowId = rowId))

    fun withSource(source: QueueSource): GenericMediaItem =
        if (track == null || track.queueSource == source) this else asRow(track, source)

    companion object {
        val EMPTY =
            GenericMediaItem(
                mediaId = "",
                uri = null,
                metadata = GenericMediaMetadata.EMPTY,
            )
    }
}