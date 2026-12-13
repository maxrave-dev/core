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
