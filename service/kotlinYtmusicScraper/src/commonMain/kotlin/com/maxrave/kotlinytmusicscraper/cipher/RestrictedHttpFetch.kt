/*
 * SimpMusic - https://github.com/maxrave-dev/SimpMusic
 * Portions adapted from MetrolistGroup/innertubex (https://github.com/MetrolistGroup/innertubex), GPL-3.0.
 *   Their copyright stays with the original authors.
 * Modifications Copyright (C) 2023-present maxrave-dev and contributors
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

package com.maxrave.kotlinytmusicscraper.cipher

import io.ktor.client.HttpClient
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.request.HttpRequestBuilder
import io.ktor.client.request.get
import io.ktor.client.statement.bodyAsChannel
import io.ktor.http.Headers
import io.ktor.http.HttpStatusCode
import io.ktor.http.Url
import io.ktor.http.isSuccess

internal data class RestrictedTextResponse(
    val status: HttpStatusCode,
    val headers: Headers,
    val body: String?,
)

/** Uses the caller's engine without inheriting its redirect policy or taking engine ownership. */
internal suspend fun HttpClient.getTextWithoutRedirects(
    url: Url,
    maxBytes: Int,
    configure: HttpRequestBuilder.() -> Unit = {},
): RestrictedTextResponse {
    val directClient =
        HttpClient(engine) {
            expectSuccess = false
            followRedirects = false
            install(HttpTimeout)
        }
    return try {
        val response = directClient.get(url, configure)
        if (response.status.isSuccess()) {
            RestrictedTextResponse(response.status, response.headers, response.bodyAsTextLimited(maxBytes))
        } else {
            response.bodyAsChannel().cancel(null)
            RestrictedTextResponse(response.status, response.headers, null)
        }
    } finally {
        directClient.close()
    }
}
