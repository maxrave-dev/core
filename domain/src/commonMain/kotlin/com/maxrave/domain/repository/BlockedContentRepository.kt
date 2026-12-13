package com.maxrave.domain.repository

import com.maxrave.domain.data.model.blocked.BlockedArtist
import com.maxrave.domain.data.model.blocked.BlockedContent
import com.maxrave.domain.data.model.blocked.BlockedSong
import kotlinx.coroutines.flow.Flow

/** The user's blocked songs and artists. */
interface BlockedContentRepository {
    val blocked: Flow<BlockedContent>

    suspend fun setSongBlocked(
        song: BlockedSong,
        blocked: Boolean,
    )

    suspend fun setArtistBlocked(
        artist: BlockedArtist,
        blocked: Boolean,
    )
}
