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

package com.maxrave.ktorext.network

import io.ktor.client.plugins.cache.storage.CacheStorage
import io.ktor.client.plugins.cache.storage.CachedResponseData
import io.ktor.http.Url
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Ktor's own storage keeps every answer for as long as the app runs, so the app grew with every song. This one keeps
 * those of the [most] addresses stored last.
 */
class RecentCacheStorage(
    private val most: Int = 32,
    private val all: CacheStorage = CacheStorage.Unlimited(),
) : CacheStorage by all {
    private val lock = Mutex()
    private val recent = LinkedHashSet<Url>()

    override suspend fun store(
        url: Url,
        data: CachedResponseData,
    ) = lock.withLock {
        all.store(url, data)
        recent.remove(url)
        recent.add(url)
        if (recent.size > most) {
            val oldest = recent.first()
            recent.remove(oldest)
            all.removeAll(oldest)
        }
    }
}
