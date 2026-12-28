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

package com.simpmusic.media_jvm.mpv

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class LinkExpiryTest {
    @Test
    fun aLinkSaysWhenItEnds() {
        assertEquals(1766840990L, linkExpiresAt("https://rr1---sn-x.googlevideo.com/videoplayback?expire=1766840990&ei=a&itag=137"))
        assertEquals(1766840990L, linkExpiresAt("https://rr1---sn-x.googlevideo.com/videoplayback?itag=137&expire=1766840990"))
        assertNull(linkExpiresAt("/music/song.mp4"))
        assertNull(linkExpiresAt("https://manifest.googlevideo.com/api/manifest/hls_playlist/expire/1766840990/a.m3u8"))
    }
}
