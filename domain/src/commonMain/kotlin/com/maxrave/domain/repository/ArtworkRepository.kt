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

import kotlinx.coroutines.flow.Flow

/**
 * The app's own store of pictures: the covers the user picked for local playlists, and the covers of
 * everything downloaded. Nothing evicts it, unlike the image cache, which stands behind it the way the
 * player cache stands behind the download cache.
 *
 * A picture is asked for by the address the database keeps: a web address, or the address
 * [savePicked] gives.
 */
interface ArtworkRepository {
    /** Returns once the store knows what it holds; at once after the first time. Never throws. */
    suspend fun awaitReady()

    /** The file with the picture at [address], or null when the store has none. Touches no disk. */
    fun storedPath(address: String): String?

    /**
     * The same for a picked cover that is not here yet: during a library sync its name comes a moment
     * before the picture. Waits for it a few seconds at most; null at once for every other address.
     */
    suspend fun awaitPicked(address: String): String?

    /** Stores a cover the user picked, a JPEG, and returns the address to keep for it; null when it could not be written. */
    suspend fun savePicked(jpeg: ByteArray): String?

    /** Tells each time a picture has come into the store. */
    fun arrivals(): Flow<Unit>
}
