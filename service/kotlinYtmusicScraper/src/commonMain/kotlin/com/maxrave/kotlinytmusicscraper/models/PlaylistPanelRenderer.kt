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

package com.maxrave.kotlinytmusicscraper.models

import kotlinx.serialization.Serializable

@Serializable
data class PlaylistPanelRenderer(
    val title: String?,
    val titleText: Runs?,
    val shortBylineText: Runs?,
    val contents: List<Content>,
    val currentIndex: Int?,
    val isInfinite: Boolean? = null,
    val numItemsToShow: Int?,
    val playlistId: String? = null,
    val continuations: List<Continuation>?,
) {
    @Serializable
    data class Content(
        val playlistPanelVideoWrapperRenderer: PlaylistPanelWrapperVideoRenderer?,
        val playlistPanelVideoRenderer: PlaylistPanelVideoRenderer?,
        val automixPreviewVideoRenderer: AutomixPreviewVideoRenderer?,
    ) {
        /**
         * The track this row stands for, whether YouTube sent it bare or wrapped.
         *
         * Callers used to read [playlistPanelVideoRenderer] alone, so every wrapped row — exactly
         * the tracks that exist as both a song and a video — resolved to null and was dropped from
         * the queue by the `mapNotNull` that built it.
         */
        val track: PlaylistPanelVideoRenderer?
            get() = playlistPanelVideoRenderer
                ?: playlistPanelVideoWrapperRenderer?.primaryRenderer?.playlistPanelVideoRenderer

        /** The alternate rendition of [track], when YouTube shipped one alongside it. */
        val counterpartTrack: PlaylistPanelVideoRenderer?
            get() = playlistPanelVideoWrapperRenderer
                ?.counterpart
                ?.firstNotNullOfOrNull { it.counterpartRenderer?.playlistPanelVideoRenderer }

        /**
         * A queue row that exists in more than one rendition.
         *
         * YouTube wraps a track like this when the same recording is available both as the audio
         * version and as a music video — it is what powers the Song/Video switch in the official
         * client. [primaryRenderer] is the one it chose to serve; [counterpart] holds the other,
         * already complete, in the same response and at no extra request.
         */
        @Serializable
        data class PlaylistPanelWrapperVideoRenderer(
            val primaryRenderer: PrimaryRenderer,
            val counterpart: List<Counterpart>? = null,
        ) {
            @Serializable
            data class PrimaryRenderer(
                val playlistPanelVideoRenderer: PlaylistPanelVideoRenderer?,
            )

            @Serializable
            data class Counterpart(
                val counterpartRenderer: CounterpartRenderer?,
            ) {
                @Serializable
                data class CounterpartRenderer(
                    val playlistPanelVideoRenderer: PlaylistPanelVideoRenderer?,
                )
            }
        }
    }
}