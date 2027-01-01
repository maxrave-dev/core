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

import io.ktor.client.plugins.cache.storage.CachedResponseData
import io.ktor.http.Headers
import io.ktor.http.HttpProtocolVersion
import io.ktor.http.HttpStatusCode
import io.ktor.http.Url
import io.ktor.util.date.GMTDate
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals

class RecentCacheStorageTest {
    @Test
    fun theAnswersOfTheAddressesStoredLastAreKept() =
        runBlocking {
            val storage = RecentCacheStorage(most = 2)
            for (name in listOf("a", "b", "a", "c")) storage.store(url(name), answer(url(name)))
            assertEquals(listOf(1, 0, 1), listOf("a", "b", "c").map { storage.findAll(url(it)).size })
        }

    private fun url(name: String) = Url("https://example.invalid/$name")

    private fun answer(url: Url) =
        CachedResponseData(
            url = url,
            statusCode = HttpStatusCode.OK,
            requestTime = GMTDate(0),
            responseTime = GMTDate(0),
            version = HttpProtocolVersion.HTTP_1_1,
            expires = GMTDate(0),
            headers = Headers.Empty,
            varyKeys = emptyMap(),
            body = ByteArray(1),
        )
}
