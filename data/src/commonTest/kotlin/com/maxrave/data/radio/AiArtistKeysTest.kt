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
