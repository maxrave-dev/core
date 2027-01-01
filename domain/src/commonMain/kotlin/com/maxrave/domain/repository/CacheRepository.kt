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

interface CacheRepository {
    suspend fun getCacheSize(cacheName: String): Long

    fun clearCache(cacheName: String)

    suspend fun getAllCacheKeys(cacheName: String): List<String>

    /**
     * Songs whose audio sits in the player cache in full, so they play with no network. A track
     * skipped halfway is left out. Always empty where there is no on-disk player cache (Desktop).
     */
    suspend fun getFullyCachedSongIds(): List<String>

    /** Drops a song's cached audio, and its cached video if there is one, from the player cache. */
    suspend fun removeCachedSong(videoId: String)

    /** Bytes on disk per downloaded song. Android only, for the watch. */
    suspend fun getDownloadedSizes(): Map<String, Long> = emptyMap()
}