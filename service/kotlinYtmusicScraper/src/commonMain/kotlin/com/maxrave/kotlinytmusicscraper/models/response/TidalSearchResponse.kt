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

package com.maxrave.kotlinytmusicscraper.models.response

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
data class TidalSearchResponse(
    @SerialName("tracks")
    val tracks: TracksResult? = null,
) {
    @Serializable
    data class TracksResult(
        @SerialName("items")
        val items: List<Item?>? = null,
        @SerialName("totalNumberOfItems")
        val totalNumberOfItems: Int? = null,
    )

    @Serializable
    data class Item(
        @SerialName("id")
        val id: Int? = null,
        @SerialName("title")
        val title: String? = null,
        @SerialName("duration")
        val duration: Int? = null,
        @SerialName("artists")
        val artists: List<Artist?>? = null,
        @SerialName("audioAnalysisAttributes")
        val audioAnalysisAttributes: AudioAnalysisAttributes? = null,
        @SerialName("isrc")
        val isrc: String? = null,
    )

    @Serializable
    data class Artist(
        @SerialName("id")
        val id: Int? = null,
        @SerialName("name")
        val name: String? = null,
        @SerialName("type")
        val type: String? = null,
    )

    @Serializable
    data class AudioAnalysisAttributes(
        @SerialName("bpm")
        val bpm: String? = null,
        @SerialName("key")
        val key: String? = null,
        @SerialName("keyScale")
        val keyScale: String? = null,
        @SerialName("scale")
        val scale: String? = null,
    )
}
