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

import com.maxrave.domain.data.model.browse.album.Track
import com.maxrave.domain.data.model.searchResult.songs.Album
import com.maxrave.domain.data.model.searchResult.songs.Artist
import com.maxrave.domain.utils.LIVE_RESULT_TYPE
import com.maxrave.kotlinytmusicscraper.models.PlaylistPanelRenderer
import com.maxrave.kotlinytmusicscraper.utils.parseTime

internal fun parseRelated(data: List<PlaylistPanelRenderer.Content>?): ArrayList<Track>? {
    if (!data.isNullOrEmpty()) {
        val listTrack: ArrayList<Track> = arrayListOf()
        data.forEach { track ->
            val title =
                track.playlistPanelVideoRenderer
                    ?.title
                    ?.runs
                    ?.get(0)
                    ?.text
            val duration =
                track.playlistPanelVideoRenderer
                    ?.lengthText
                    ?.runs
                    ?.get(0)
                    ?.text
            val durationSeconds =
                track.playlistPanelVideoRenderer
                    ?.lengthText
                    ?.runs
                    ?.firstOrNull()
                    ?.text
                    ?.parseTime()
            val longByTextRuns = track.playlistPanelVideoRenderer?.longBylineText?.runs
            val artist: ArrayList<Artist> = arrayListOf()
            val album: ArrayList<Album> = arrayListOf()
            if (!longByTextRuns.isNullOrEmpty()) {
                for (i in longByTextRuns.indices) {
                    if (longByTextRuns[i].navigationEndpoint?.browseEndpoint?.browseId != null) {
                        if (longByTextRuns[i]
                                .navigationEndpoint
                                ?.browseEndpoint
                                ?.browseId
                                ?.startsWith("UC") == true
                        ) {
                            val artistName = longByTextRuns[i].text
                            val artistId =
                                longByTextRuns[i].navigationEndpoint?.browseEndpoint?.browseId
                            artist.add(Artist(artistId ?: "", artistName))
                        } else if (longByTextRuns[i].navigationEndpoint?.browseEndpoint?.browseId?.startsWith(
                                "MP",
                            ) == true
                        ) {
                            val albumName = longByTextRuns[i].text
                            val albumId =
                                longByTextRuns[i].navigationEndpoint?.browseEndpoint?.browseId
                            album.add(Album(albumId ?: "", albumName))
                        }
                    }
                }
                if (artist.isEmpty()) {
                    val artistName = longByTextRuns[0].text
                    val artistId = longByTextRuns[0].navigationEndpoint?.browseEndpoint?.browseId
                    artist.add(Artist(artistId ?: "", artistName))
                }
            }
            val videoId =
                track.playlistPanelVideoRenderer
                    ?.navigationEndpoint
                    ?.watchEndpoint
                    ?.videoId
            val musicVideoType =
                track.playlistPanelVideoRenderer
                    ?.navigationEndpoint
                    ?.watchEndpoint
                    ?.watchEndpointMusicSupportedConfigs
                    ?.watchEndpointMusicConfig
                    ?.musicVideoType
            val thumbnail =
                track.playlistPanelVideoRenderer
                    ?.thumbnail
                    ?.thumbnails
                    ?.toListThumbnail()
            listTrack.add(
                Track(
                    album = album.firstOrNull(),
                    artists = artist,
                    duration = duration ?: "",
                    durationSeconds = durationSeconds,
                    isAvailable = true,
                    isExplicit = false,
                    likeStatus = "INDIFFERENT",
                    thumbnails = thumbnail,
                    title = title ?: "",
                    videoId = videoId ?: "",
                    videoType = musicVideoType,
                    category = "MUSIC",
                    feedbackTokens = null,
                    resultType = if (track.playlistPanelVideoRenderer?.isLive == true) LIVE_RESULT_TYPE else null,
                    year = null,
                ),
            )
        }
        return listTrack
    } else {
        return null
    }
}