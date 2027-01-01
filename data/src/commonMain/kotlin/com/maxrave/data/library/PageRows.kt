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

package com.maxrave.data.library

import com.maxrave.common.Config
import com.maxrave.domain.data.entities.EpisodeEntity
import com.maxrave.domain.data.entities.PodcastsEntity
import com.maxrave.domain.data.model.browse.album.Track
import com.maxrave.domain.data.model.podcast.PodcastBrowse
import com.maxrave.domain.repository.SongRepository
import com.maxrave.domain.utils.toSongEntity
import kotlinx.coroutines.flow.firstOrNull

/** Rows for the songs of a list that is stored, so that it opens without a network. They are not "recently added". */
suspend fun SongRepository.remember(tracks: List<Track>) =
    tracks.forEach { track ->
        // toSongEntity takes the last thumbnail of the list, which an empty list does not have.
        val row = track.copy(thumbnails = track.thumbnails?.ifEmpty { null }).toSongEntity()
        insertSong(row.copy(inLibrary = Config.REMOVED_SONG_DATE_TIME)).firstOrNull()
    }

fun PodcastBrowse.toPodcastsEntity(id: String) =
    PodcastsEntity(
        podcastId = id,
        title = title,
        authorId = author.id.orEmpty(),
        authorName = author.name,
        authorThumbnail = authorThumbnail,
        description = description,
        thumbnail = thumbnail.lastOrNull()?.url,
        listEpisodes = listEpisode.map { it.videoId },
    )

fun PodcastBrowse.EpisodeItem.toEpisodeEntity(podcastId: String) =
    EpisodeEntity(
        videoId = videoId,
        podcastId = podcastId,
        title = title,
        authorName = author.name,
        authorId = author.id.orEmpty(),
        description = description,
        createdDay = createdDay,
        durationString = durationString,
        thumbnail = thumbnail.lastOrNull()?.url,
    )
