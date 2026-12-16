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
    /**
     * The language ([label] is in it) of the request that returned this genre, so the label can be
     * shared with the lyrics server under the right language. Null for genres stored before it was kept.
     */
    val hl: String? = null,
)
