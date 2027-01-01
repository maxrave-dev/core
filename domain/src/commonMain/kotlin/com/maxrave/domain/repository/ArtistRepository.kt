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

package com.maxrave.domain.repository

import com.maxrave.domain.data.entities.ArtistEntity
import com.maxrave.domain.data.entities.ArtistMotionEntity
import com.maxrave.domain.data.model.browse.artist.ArtistBrowse
import com.maxrave.domain.utils.Resource
import kotlinx.coroutines.flow.Flow
import kotlinx.datetime.LocalDateTime

interface ArtistRepository {
    fun getAllArtists(limit: Int): Flow<List<ArtistEntity>>

    fun getArtistById(id: String): Flow<ArtistEntity?>

    suspend fun insertArtist(artistEntity: ArtistEntity)

    suspend fun updateArtistImage(
        channelId: String,
        thumbnail: String,
    )

    suspend fun updateArtistNameLogo(
        channelId: String,
        nameLogoUrl: String?,
        nameLogoColor: String?,
    )

    /**
     * The cached Apple Music animated artwork for this artist, or null when it has never been
     * looked up. A row whose urls are all null means "looked up, has none" — see
     * [com.maxrave.domain.data.entities.ArtistMotionEntity].
     */
    suspend fun getArtistMotion(channelId: String): ArtistMotionEntity?

    suspend fun upsertArtistMotion(motion: ArtistMotionEntity)

    /**
     * Records the follow locally, and mirrors it onto the YouTube account when that is enabled.
     *
     * Returns null when mirroring is off or was not attempted, true when the account was updated,
     * false when the call failed — the caller decides whether that is worth telling the user
     * about. The local flag is written either way: Follow must not depend on the network.
     */
    suspend fun updateFollowedStatus(
        channelId: String,
        followedStatus: Int,
    ): Boolean?

    /**
     * Subscribes to every artist already followed locally.
     *
     * Turning the setting on is a statement about the whole library, not about the next artist
     * tapped — without this, artists followed before the switch stay invisible to the account.
     * Emits the number that succeeded and the number attempted.
     */
    fun syncFollowedArtistsToYouTube(): Flow<Pair<Int, Int>>

    fun getFollowedArtists(): Flow<List<ArtistEntity>>

    suspend fun updateArtistInLibrary(
        inLibrary: LocalDateTime,
        channelId: String,
    )

    fun getArtistData(channelId: String): Flow<Resource<ArtistBrowse>>
}