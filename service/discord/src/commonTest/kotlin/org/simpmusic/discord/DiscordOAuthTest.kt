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

package org.simpmusic.discord

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

class DiscordOAuthTest {
    // RFC 7636, Appendix B.
    @Test
    fun codeChallengeMatchesTheRfcExample() {
        assertEquals(
            "E9Melhoa2OwvFrEMTJguCHaoeK1t8URWbuGJSstw-cM",
            DiscordOAuth.codeChallenge("dBjftJeZ4CVP-mB92K27uhbUJU1p1r_wW1gFWFOEjXk"),
        )
    }

    @Test
    fun authorizeUrlCarriesTheChallengeOfItsOwnVerifier() {
        configDiscord("1234")
        val login = DiscordOAuth.newLogin()

        assertTrue(login.authorizeUrl.startsWith("https://discord.com/oauth2/authorize?"))
        assertTrue("client_id=1234" in login.authorizeUrl)
        assertTrue("code_challenge=${DiscordOAuth.codeChallenge(login.codeVerifier)}" in login.authorizeUrl)
        assertTrue("state=${login.state}" in login.authorizeUrl)
        assertEquals(43, login.codeVerifier.length)
        assertNotEquals(login.codeVerifier, DiscordOAuth.newLogin().codeVerifier)
    }
}
