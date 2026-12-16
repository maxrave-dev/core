package com.maxrave.domain.data.player

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update

/**
 * The videos YouTube answered "unavailable" for, for example because they were removed. The stream
 * repository marks a video here when YouTube says so and clears it when its stream resolves, and
 * the player reads it to tell a track that will never load from one that failed for a passing
 * reason, such as the network (#3027).
 *
 * In memory, like [LiveStreamRegistry]: the next resolution asks YouTube again anyway.
 */
object UnavailableVideoRegistry {
    private val unavailableVideoIds = MutableStateFlow<Set<String>>(emptySet())

    fun isUnavailable(videoId: String): Boolean = videoId in unavailableVideoIds.value

    fun recordAvailability(
        videoId: String,
        unavailable: Boolean,
    ) = unavailableVideoIds.update { if (unavailable) it + videoId else it - videoId }
}
