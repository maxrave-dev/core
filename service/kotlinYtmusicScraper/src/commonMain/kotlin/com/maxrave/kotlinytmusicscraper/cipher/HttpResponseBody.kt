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

import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsChannel
import io.ktor.http.contentLength
import io.ktor.utils.io.cancel
import io.ktor.utils.io.readAvailable

/** Reads a response body while enforcing a byte limit before and during streaming. */
public suspend fun HttpResponse.bodyAsTextLimited(maxBytes: Int): String {
    require(maxBytes > 0) { "Maximum response size must be positive" }
    val channel = bodyAsChannel()
    val declaredLength = contentLength()
    if (declaredLength != null && declaredLength > maxBytes) {
        channel.cancel(null)
        throw IllegalStateException("Response exceeded the $maxBytes byte limit")
    }

    val readBuffer = ByteArray(minOf(DEFAULT_READ_BUFFER_SIZE, maxBytes))
    var bytes = ByteArray(minOf(declaredLength?.toInt() ?: DEFAULT_READ_BUFFER_SIZE, maxBytes))
    var size = 0
    try {
        while (true) {
            val count = channel.readAvailable(readBuffer, 0, readBuffer.size)
            if (count == -1) break
            if (count == 0) continue
            if (size > maxBytes - count) {
                throw IllegalStateException("Response exceeded the $maxBytes byte limit")
            }
            if (size + count > bytes.size) {
                bytes = bytes.copyOf(minOf(maxBytes, maxOf(size + count, bytes.size * 2)))
            }
            readBuffer.copyInto(bytes, destinationOffset = size, endIndex = count)
            size += count
        }
    } catch (error: Throwable) {
        channel.cancel(error)
        throw error
    }
    return bytes.decodeToString(endIndex = size)
}

private const val DEFAULT_READ_BUFFER_SIZE = 8 * 1024
