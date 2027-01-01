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

package com.maxrave.ktorext.crypto

import java.time.Instant
import java.util.*
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

actual class Hmac actual constructor(algorithm: String, secretKey: String) {
    private var tokenTtl: Long = 300000 // 5 minutes in milliseconds
    private val mac: Mac by lazy {
        try {
            Mac.getInstance(algorithm).apply {
                init(SecretKeySpec(secretKey.toByteArray(), algorithm))
            }
        } catch (e: Exception) {
            throw RuntimeException("Failed to initialize HMAC", e)
        }
    }

    actual fun getMacTimestampPair(uri: String): Pair<String, String> {
        val timestamp = Instant.now().toEpochMilli().toString()
        val data = "$timestamp$uri"
        val hmac = this.generateHmac(data)
        return hmac to timestamp
    }

    /**
     * Generate HMAC token for given data
     *
     * @param data The data to generate HMAC for
     * @return Base64 encoded HMAC token
     */
    // Mac is not thread-safe, and this one instance signs every request: two signed at once (deleting
    // lyrics votes on the lyrics and the translation together) corrupt each other's digest, and the
    // server answers both with "Invalid HMAC token".
    actual fun generateHmac(data: String): String = Base64.getEncoder().encodeToString(synchronized(mac) { mac.doFinal(data.toByteArray()) })

    /**
     * Validate HMAC token for given data
     *
     * @param data The data that was used to generate HMAC
     * @param hmac The HMAC token to validate
     * @return True if HMAC is valid, false otherwise
     */
    actual fun validateHmac(
        data: String,
        hmac: String,
    ): Boolean {
        val calculatedHmac = generateHmac(data)
        return calculatedHmac == hmac
    }

    /**
     * Validate timestamp to prevent replay attacks
     *
     * @param timestamp The timestamp to validate (in milliseconds)
     * @return True if timestamp is within allowed time window
     */
    actual fun isValidTimestamp(timestamp: String): Boolean {
        val requestTime = timestamp.toLongOrNull() ?: return false
        val currentTime = System.currentTimeMillis()
        return (currentTime - requestTime) < tokenTtl
    }
}