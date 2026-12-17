package org.simpmusic.lyrics.models.request

import kotlinx.serialization.Serializable

/**
 * What the device knows about one song's audio, for `POST /v1/audio-analysis`. Only [videoId] is
 * required: a field left null is not sent, and the server keeps what it already holds for it.
 * [hl] is the language the [genres] labels were fetched in, so it travels with them only.
 */
@Serializable
data class AudioAnalysisBody(
    val videoId: String,
    val hl: String? = null,
    val loudnessDb: Double? = null,
    val lengthSeconds: Int? = null,
    val bpm: Int? = null,
    val musicKey: String? = null,
    val keyScale: String? = null,
    val genres: List<GenreBody>? = null,
) {
    /** True when there is nothing to send beyond the id. */
    fun isEmpty(): Boolean =
        loudnessDb == null &&
            lengthSeconds == null &&
            bpm == null &&
            musicKey == null &&
            keyScale == null &&
            genres.isNullOrEmpty()
}

@Serializable
data class GenreBody(
    val id: String,
    val label: String,
)
