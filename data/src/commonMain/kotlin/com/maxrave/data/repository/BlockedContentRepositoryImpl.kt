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

package com.maxrave.data.repository

import com.maxrave.data.db.datasource.LocalDataSource
import com.maxrave.domain.data.entities.BlockedArtistEntity
import com.maxrave.domain.data.entities.BlockedSongEntity
import com.maxrave.domain.data.model.blocked.BlockedArtist
import com.maxrave.domain.data.model.blocked.BlockedContent
import com.maxrave.domain.data.model.blocked.BlockedSong
import com.maxrave.domain.repository.BlockedContentRepository
import com.maxrave.logger.Logger
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.withContext
import kotlin.time.Clock

private const val TAG = "BlockedContent"

internal class BlockedContentRepositoryImpl(
    private val localDataSource: LocalDataSource,
) : BlockedContentRepository {
    override val blocked: Flow<BlockedContent> =
        combine(localDataSource.getBlockedSongs(), localDataSource.getBlockedArtists()) { songs, artists ->
            BlockedContent(
                songs = songs.map { BlockedSong(it.videoId, it.title, it.artists, it.thumbnail) },
                artists = artists.map { BlockedArtist(it.channelId, it.name, it.thumbnail) },
            )
        }.flowOn(Dispatchers.IO)

    override suspend fun setSongBlocked(
        song: BlockedSong,
        blocked: Boolean,
    ) = withContext(Dispatchers.IO) {
        if (blocked) {
            localDataSource.insertBlockedSong(BlockedSongEntity(song.videoId, song.title, song.artists, song.thumbnail, now()))
        } else {
            localDataSource.deleteBlockedSong(song.videoId)
        }
        Logger.i(TAG, "Song ${song.videoId} blocked=$blocked")
    }

    override suspend fun setArtistBlocked(
        artist: BlockedArtist,
        blocked: Boolean,
    ) = withContext(Dispatchers.IO) {
        localDataSource.setArtistBlocked(
            BlockedArtistEntity(artist.id ?: artist.name, artist.id, artist.name, artist.thumbnail, now()),
            blocked,
        )
        Logger.i(TAG, "Artist ${artist.id} blocked=$blocked")
    }

    private fun now() = Clock.System.now().toEpochMilliseconds()
}
