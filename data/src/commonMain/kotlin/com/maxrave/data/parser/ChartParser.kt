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

package com.maxrave.data.parser

import com.maxrave.domain.data.model.browse.artist.ResultPlaylist
import com.maxrave.domain.data.model.home.chart.Artists
import com.maxrave.domain.data.model.home.chart.Chart
import com.maxrave.domain.data.model.home.chart.ChartItemPlaylist
import com.maxrave.domain.data.model.home.chart.ChartPodcasts
import com.maxrave.domain.data.model.home.chart.ItemArtist
import com.maxrave.kotlinytmusicscraper.models.MusicCarouselShelfRenderer
import com.maxrave.kotlinytmusicscraper.models.SectionListRenderer

internal fun parseChart(data: SectionListRenderer?): Chart? {
    val content = data?.contents ?: return null
    val listArtistItem: ArrayList<ItemArtist> = arrayListOf()
    val listItemPlaylist: ArrayList<ChartItemPlaylist> = arrayListOf()
    var podcasts: ChartPodcasts? = null
    content.forEach {
        val contents = it.musicCarouselShelfRenderer?.contents ?: return@forEach
        val pageType =
            contents
                .firstOrNull()
                ?.musicResponsiveListItemRenderer
                ?.navigationEndpoint
                ?.browseEndpoint
                ?.browseEndpointContextSupportedConfigs
                ?.browseEndpointContextMusicConfig
                ?.pageType
        if (pageType == "MUSIC_PAGE_TYPE_ARTIST") {
            parseArtistChart(contents)?.let { listArtistItem.addAll(it) }
        } else if (pageType == "MUSIC_PAGE_TYPE_PODCAST_SHOW_DETAIL_PAGE") {
            // Same ranked rows as the artist chart; the second column is the show's author.
            parseArtistChart(contents)?.takeIf { shows -> shows.isNotEmpty() }?.let { shows ->
                podcasts =
                    ChartPodcasts(
                        title =
                            it.musicCarouselShelfRenderer
                                ?.header
                                ?.musicCarouselShelfBasicHeaderRenderer
                                ?.title
                                ?.runs
                                ?.firstOrNull()
                                ?.text ?: "",
                        shows = shows,
                    )
            }
        } else {
            // Only two-row playlist cards belong here. A shelf of list rows — the US chart's "Weekly
            // top podcast shows" — used to hit `return null` and blank the whole chart.
            val playlists =
                contents.mapNotNull { contentItem ->
                    val item = contentItem.musicTwoRowItemRenderer ?: return@mapNotNull null
                    ResultPlaylist(
                        id = item.navigationEndpoint?.browseEndpoint?.browseId ?: return@mapNotNull null,
                        thumbnails =
                            item.thumbnailRenderer
                                ?.musicThumbnailRenderer
                                ?.thumbnail
                                ?.thumbnails
                                ?.toListThumbnail() ?: emptyList(),
                        title = item.title?.runs?.firstOrNull()?.text ?: "",
                        author = item.subtitle?.runs?.joinToString(separator = " ") { it.text } ?: "",
                    )
                }
            if (playlists.isNotEmpty()) {
                listItemPlaylist.add(
                    ChartItemPlaylist(
                        title =
                            it.musicCarouselShelfRenderer
                                ?.header
                                ?.musicCarouselShelfBasicHeaderRenderer
                                ?.title
                                ?.runs
                                ?.firstOrNull()
                                ?.text ?: "",
                        playlists = playlists,
                    ),
                )
            }
        }
    }
    return Chart(
        artists = Artists(itemArtists = listArtistItem, playlist = ""),
        countries = null,
        listChartItem = listItemPlaylist,
        podcasts = podcasts,
    )
}

internal fun parseArtistChart(contents: List<MusicCarouselShelfRenderer.Content>?): ArrayList<ItemArtist>? =
    if (contents != null) {
        val artists: ArrayList<ItemArtist> = arrayListOf()
        for (i in contents.indices) {
            val content = contents[i]
            if (content.musicResponsiveListItemRenderer != null) {
                val title =
                    content.musicResponsiveListItemRenderer
                        ?.flexColumns
                        ?.get(0)
                        ?.musicResponsiveListItemFlexColumnRenderer
                        ?.text
                        ?.runs
                        ?.get(
                            0,
                        )?.text
                val subscriber =
                    content.musicResponsiveListItemRenderer
                        ?.flexColumns
                        ?.get(1)
                        ?.musicResponsiveListItemFlexColumnRenderer
                        ?.text
                        ?.runs
                        ?.get(
                            0,
                        )?.text
                val thumbnails =
                    content.musicResponsiveListItemRenderer
                        ?.thumbnail
                        ?.musicThumbnailRenderer
                        ?.thumbnail
                        ?.thumbnails
                val artistId =
                    content.musicResponsiveListItemRenderer
                        ?.navigationEndpoint
                        ?.browseEndpoint
                        ?.browseId
                artists.add(
                    ItemArtist(
                        browseId = artistId ?: "",
                        rank = "${i + 1}",
                        subscribers = subscriber ?: "",
                        thumbnails = thumbnails?.toListThumbnail() ?: listOf(),
                        title = title ?: "",
                        trend = "",
                    ),
                )
            }
        }
        artists
    } else {
        null
    }