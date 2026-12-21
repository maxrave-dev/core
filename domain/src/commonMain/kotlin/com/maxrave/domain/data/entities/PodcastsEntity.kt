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

package com.maxrave.domain.data.entities

import androidx.room.Embedded
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey
import androidx.room.Relation
import com.maxrave.domain.data.type.PlaylistType
import com.maxrave.domain.data.type.RecentlyType
import com.maxrave.domain.extension.now
import kotlinx.datetime.LocalDateTime

@Entity(tableName = "podcast_table")
data class PodcastsEntity(
    @PrimaryKey
    val podcastId: String, // Generating a unique identifier for podcast
    val title: String,
    val authorId: String,
    val authorName: String,
    val authorThumbnail: String?,
    val description: String?,
    val thumbnail: String?,
    val isFavorite: Boolean = false,
    val inLibrary: LocalDateTime = now(),
    val favoriteTime: LocalDateTime? = null, // Nullable to allow for non-favorite podcasts
    val listEpisodes: List<String>, // List of episode video IDs
) : RecentlyType,
    PlaylistType {
    override fun objectType(): RecentlyType.Type = RecentlyType.Type.PLAYLIST

    override fun playlistType(): PlaylistType.Type = PlaylistType.Type.PODCAST
}

@Entity(
    tableName = "podcast_episode_table",
    foreignKeys = [
        ForeignKey(
            entity = PodcastsEntity::class,
            parentColumns = ["podcastId"],
            childColumns = ["podcastId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [Index("podcastId")], // Add this line to create an index
)
data class EpisodeEntity(
    @PrimaryKey
    val videoId: String,
    val podcastId: String, // Foreign key to link to parent podcast
    val title: String,
    val authorName: String,
    val authorId: String,
    val description: String?,
    val createdDay: String?,
    val durationString: String?,
    val thumbnail: String? = null,
)

class PodcastWithEpisodes(
    @Embedded val podcast: PodcastsEntity,
    @Relation(
        parentColumn = "podcastId",
        entityColumn = "podcastId",
    )
    val episodes: List<EpisodeEntity>,
)