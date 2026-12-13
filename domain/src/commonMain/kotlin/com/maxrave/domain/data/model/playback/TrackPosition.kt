package com.maxrave.domain.data.model.playback

/** Where a podcast episode or long track stopped. */
data class TrackPosition(
    val positionMs: Long,
    val durationMs: Long,
)
