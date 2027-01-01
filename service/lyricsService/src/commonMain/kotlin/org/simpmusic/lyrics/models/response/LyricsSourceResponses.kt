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

package org.simpmusic.lyrics.models.response

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/** lrc.red's search answer. [LrcRedResult.lyricsUrl] serves the lyrics as TTML. */
@Serializable
internal data class LrcRedSearchResponse(
    val results: List<LrcRedResult> = emptyList(),
)

@Serializable
internal data class LrcRedResult(
    val id: String? = null,
    @SerialName("track_name") val trackName: String? = null,
    @SerialName("artist_name") val artistName: String? = null,
    val duration: Double? = null,
    val lyricsUrl: String? = null,
    /** "word", "line" or "none". */
    @SerialName("timing_type") val timingType: String? = null,
)

@Serializable
internal data class KuGouSongSearchResponse(
    val data: Data? = null,
) {
    @Serializable
    data class Data(
        val info: List<KuGouSong> = emptyList(),
    )
}

@Serializable
internal data class KuGouSong(
    /** Names the recording; its lyrics are looked up by this. */
    val hash: String = "",
    val songname: String = "",
    val singername: String = "",
    val duration: Int = 0,
)

@Serializable
internal data class KuGouLyricsSearchResponse(
    val candidates: List<KuGouLyricsCandidate> = emptyList(),
)

@Serializable
internal data class KuGouLyricsCandidate(
    val id: String = "",
    val accesskey: String = "",
)

@Serializable
internal data class KuGouLyricsFileResponse(
    /** The file, in Base64. */
    val content: String = "",
)

@Serializable
internal data class NetEaseSearchResponse(
    val result: Result? = null,
) {
    @Serializable
    data class Result(
        val songs: List<NetEaseSong> = emptyList(),
    )
}

@Serializable
internal data class NetEaseSong(
    val id: Long = 0,
    val name: String = "",
    @SerialName("ar") val artists: List<Artist> = emptyList(),
    @SerialName("dt") val durationMs: Long = 0,
) {
    @Serializable
    data class Artist(
        val name: String? = null,
    )
}

@Serializable
internal data class NetEaseLyricsResponse(
    /** Line by line. */
    val lrc: Text? = null,
    /** Word by word, for part of the catalogue. */
    val yrc: Text? = null,
) {
    @Serializable
    data class Text(
        val lyric: String? = null,
    )
}
