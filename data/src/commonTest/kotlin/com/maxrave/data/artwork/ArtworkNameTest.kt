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

package com.maxrave.data.artwork

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ArtworkNameTest {
    /** The values of desktopRust/src/artwork/store.rs: the window reads the files this names. */
    @Test
    fun namesAreTheOnesTheDesktopWindowLooksFor() {
        val google = "771725db070c08110e2b9d5299ca3e5f438d85afb59bfef019bcf9d43a2ffcf2"
        val channel = "1db30d6a560f1dcf32d2a9de29f7f1edb7710dc225aa92c20a5c75dab820b647"
        val video = "eda0e32f0deab7f23171ef6fcc893ff010c71d37ba11d8131dbc479462a065fd"
        listOf(
            "simpmusic-artwork:cover_991.jpg" to "cover_991.jpg",
            "file:/home/a%20b/cover_991.jpg" to "cover_991.jpg",
            "file:///C:/covers/cover_991.jpg" to "cover_991.jpg",
            "simpmusic-artwork:../cover_991.jpg" to null,
            "simpmusic-artwork:cover_.jpg" to null,
            "simpmusic-artwork:cover_12345678901.jpg" to null,
            "file:/home/me/holiday.jpg" to null,
            "content://media/1" to null,
            "" to null,
            "https://lh3.googleusercontent.com/abc_DEF-1=w544-h544-l90-rj" to google,
            "http://lh3.googleusercontent.com/abc_DEF-1=w120-h120" to google,
            "https://lh3.googleusercontent.com/abc_DEF-1=s1200" to google,
            "https://lh3.googleusercontent.com/abc_DEF-1" to google,
            "https://yt3.ggpht.com/ytc/AbC=s88-c-k" to channel,
            "https://i.ytimg.com/vi/dQw4w9WgXcQ/hq720.jpg?sqp=-oay&rs=AMz" to video,
            "http://i.ytimg.com/vi/dQw4w9WgXcQ/maxresdefault.jpg" to video,
            "https://i.ytimg.com/vi_webp/dQw4w9WgXcQ/sddefault.webp" to video,
            "https://i.ytimg.com/pl_c/PLx/studio_square_thumbnail.jpg?sqp=a&rs=b" to
                "0deea29598cf3f442c2c154ee0f59a1349855266286278a0a94029b89b06d150",
            "https://example.com/a=w100.jpg" to "38ed978dc6ef11f38d14cb4ff0971c101c2f9a4a5a919ed83f5cd8476f42095f",
        ).forEach { (address, name) -> assertEquals(name, artworkName(address), address) }
    }

    @Test
    fun aVideoIsAskedForItsLargestPictureFirst() {
        assertEquals(
            listOf(
                "https://i.ytimg.com/vi/dQw4w9WgXcQ/maxresdefault.jpg",
                "https://i.ytimg.com/vi/dQw4w9WgXcQ/hq720.jpg?sqp=a",
                "https://i.ytimg.com/vi/dQw4w9WgXcQ/hqdefault.jpg",
            ),
            fetchAddresses("http://i.ytimg.com/vi/dQw4w9WgXcQ/hq720.jpg?sqp=a"),
        )
    }

    @Test
    fun aGoogleCoverIsAskedForAtTheSideTheStoreKeeps() {
        assertEquals(
            listOf("https://lh3.googleusercontent.com/abc=w960-h960-l90-rj"),
            fetchAddresses("https://lh3.googleusercontent.com/abc=w60-h60-l90-rj"),
        )
        assertEquals(listOf("https://yt3.ggpht.com/abc=s960-c-k"), fetchAddresses("https://yt3.ggpht.com/abc=s88-c-k"))
        assertEquals(listOf("https://example.com/a.png"), fetchAddresses("https://example.com/a.png"))
        assertEquals(emptyList(), fetchAddresses("simpmusic-artwork:cover_1.jpg"))
    }

    @Test
    fun aPickedCoverIsNamedAfterWhatIsInIt() {
        // java.util.Arrays.hashCode(byte[]{1, -1}) is 991.
        assertEquals("cover_991.jpg", pickedCoverName(byteArrayOf(1, -1)))
        assertTrue(isPickedName(pickedCoverName(ByteArray(64) { it.toByte() })))
    }

    @Test
    fun onlyPicturesTheLoadersReadAreKept() {
        assertTrue(isPicture(byteArrayOf(-1, -40, -1, 0)))
        assertTrue(isPicture("RIFF0000WEBPVP8 ".encodeToByteArray()))
        assertFalse(isPicture("<html>".encodeToByteArray()))
        assertFalse(isPicture(ByteArray(0)))
    }
}
