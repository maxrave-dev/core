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

package com.maxrave.data.radio

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** How an AiSList handle and an artist credit are brought to the same key. */
class AiArtistKeysTest {
    @Test
    fun `a name with spaces and punctuation meets its handle`() {
        assertEquals(normalizeAiArtistKey("@PinLAStudio"), normalizeAiArtistKey("PinLA Studio"))
        assertEquals("sadpianovibes", normalizeAiArtistKey("Sad Piano-Vibes!"))
    }

    @Test
    fun `letters outside ASCII are kept`() {
        assertEquals("sơntùngmtp", normalizeAiArtistKey("Sơn Tùng M-TP"))
    }

    @Test
    fun `keys under three characters are dropped`() {
        assertNull(normalizeAiArtistKey("@s"))
        assertNull(normalizeAiArtistKey("--"))
    }

    @Test
    fun `comments and blank lines are skipped, and a stored list parses back unchanged`() {
        val keys = parseAiArtistKeys("! Title: AISList\n!\n\n@QMIIR\n  @GalaxyMusic  \n@s\n")
        assertEquals(setOf("qmiir", "galaxymusic"), keys)
        assertEquals(keys, parseAiArtistKeys(keys.joinToString("\n")))
    }

    @Test
    fun `a real artist is not on a list of other channels`() {
        val keys = parseAiArtistKeys("@QMIIR\n@GalaxyMusic")
        assertTrue(normalizeAiArtistKey("Zara Larsson")!! !in keys)
    }
}
