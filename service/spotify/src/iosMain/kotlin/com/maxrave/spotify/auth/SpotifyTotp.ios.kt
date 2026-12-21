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

package com.maxrave.spotify.auth

import com.maxrave.ktorext.crypto.nativeHmac

actual fun generateTotp(secret: String, timestamp: Long): String {
    val alphabet = "ABCDEFGHIJKLMNOPQRSTUVWXYZ234567"
    var value = 0
    var bits = 0
    val decoded = mutableListOf<Byte>()
    for (char in secret.uppercase().trimEnd('=')) {
        val digit = alphabet.indexOf(char)
        require(digit >= 0) { "Invalid Base32 secret" }
        value = (value shl 5) or digit
        bits += 5
        if (bits >= 8) {
            bits -= 8
            decoded += (value ushr bits).toByte()
        }
    }
    val counter = timestamp / 30_000L
    val message = ByteArray(8) { index -> (counter ushr ((7 - index) * 8)).toByte() }
    val mac = nativeHmac("HmacSHA1", decoded.toByteArray(), message)
    val offset = mac.last().toInt() and 15
    val binary = ((mac[offset].toInt() and 127) shl 24) or
        ((mac[offset + 1].toInt() and 255) shl 16) or
        ((mac[offset + 2].toInt() and 255) shl 8) or (mac[offset + 3].toInt() and 255)
    return (binary % 1_000_000).toString().padStart(6, '0')
}
