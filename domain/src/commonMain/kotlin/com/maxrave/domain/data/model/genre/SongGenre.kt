package com.maxrave.domain.data.model.genre

import kotlinx.serialization.Serializable

/**
 * One genre YouTube Music tags a song with: a chip above the song's radio.
 *
 * [id] is the `G…E` part of the chip's `RDATG…E` playlist id. It is the same in every language and
 * region measured on 2026-12-15 (hl=en, vi, ja; gl=US, VN), while the chip SET changes with the
 * region (one song: three chips in the US, one in Vietnam). Statistics therefore group by [id] and
 * only print [label].
 */
@Serializable
data class SongGenre(
    val id: String,
    val label: String,
)
