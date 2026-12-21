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

import kotlin.test.*

class HmacTest {
    @Test fun sha256KnownVectorAndValidation() {
        val signer = Hmac("HmacSHA256", "key")
        val message = "The quick brown fox jumps over the lazy dog"
        assertEquals("97yD9DBThCSxMpjmqm+xQ+9NWaFJRhdZl0edvC0aPNg=", signer.generateHmac(message))
        assertTrue(signer.validateHmac(message, signer.generateHmac(message)))
        assertFalse(signer.validateHmac(message + ".", signer.generateHmac(message)))
    }
    @Test fun timestampPairAndInvalidInput() {
        val signer = Hmac("HmacSHA256", "key")
        val (mac, timestamp) = signer.getMacTimestampPair("/v1")
        assertTrue(signer.isValidTimestamp(timestamp))
        assertTrue(signer.validateHmac(timestamp + "/v1", mac))
        assertFalse(signer.isValidTimestamp("invalid"))
        assertFalse(signer.isValidTimestamp("0"))
        assertFalse(signer.isValidTimestamp(Long.MAX_VALUE.toString()))
    }
}
