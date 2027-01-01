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

import com.maxrave.data.artwork.ArtworkStore
import com.maxrave.data.artwork.PICKED_SCHEME
import com.maxrave.data.artwork.artworkName
import com.maxrave.data.artwork.pickedCoverName
import com.maxrave.data.artwork.pickedName
import com.maxrave.domain.repository.ArtworkRepository
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.time.Duration.Companion.seconds

private val PICTURE_WAIT = 10.seconds

internal class ArtworkRepositoryImpl(
    private val store: ArtworkStore,
) : ArtworkRepository {
    override suspend fun awaitReady() = store.awaitReady()

    override fun storedPath(address: String): String? = artworkName(address)?.takeIf { it in store.names.value }?.let { store.path(it).toString() }

    override suspend fun awaitPicked(address: String): String? {
        val name = pickedName(address) ?: return null
        return withTimeoutOrNull(PICTURE_WAIT) {
            store.names.first { name in it }
            store.path(name).toString()
        }
    }

    override suspend fun savePicked(jpeg: ByteArray): String? {
        val name = pickedCoverName(jpeg)
        return if (store.write(name, jpeg)) PICKED_SCHEME + name else null
    }

    override fun arrivals(): Flow<Unit> = store.names.drop(1).map { }
}
