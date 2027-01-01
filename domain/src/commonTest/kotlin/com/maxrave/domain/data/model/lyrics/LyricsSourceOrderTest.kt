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

package com.maxrave.domain.data.model.lyrics

import com.maxrave.domain.data.model.lyrics.LyricsSource.BETTER_LYRICS
import com.maxrave.domain.data.model.lyrics.LyricsSource.KUGOU
import com.maxrave.domain.data.model.lyrics.LyricsSource.LRCLIB
import com.maxrave.domain.data.model.lyrics.LyricsSource.LRC_RED
import com.maxrave.domain.data.model.lyrics.LyricsSource.NETEASE
import com.maxrave.domain.data.model.lyrics.LyricsSource.SIMPMUSIC
import com.maxrave.domain.data.model.lyrics.LyricsSource.SPOTIFY
import com.maxrave.domain.data.model.lyrics.LyricsSource.YOUTUBE
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class LyricsSourceOrderTest {
    private fun List<LyricsSourceSetting>.enabled(source: LyricsSource) = first { it.source == source }.enabled

    @Test
    fun theOldMainProviderStaysOnTop() {
        val default = LyricsSourceOrder.read(null, "simpmusic", spotifyOn = false)
        assertEquals(listOf(SIMPMUSIC, SPOTIFY, LRCLIB, BETTER_LYRICS, LRC_RED, KUGOU, NETEASE, YOUTUBE), default.map { it.source })
        assertFalse(default.enabled(YOUTUBE))
        assertFalse(default.enabled(SPOTIFY))

        val youtube = LyricsSourceOrder.read("", "youtube", spotifyOn = true)
        assertEquals(YOUTUBE, youtube.first().source)
        assertTrue(youtube.enabled(YOUTUBE))
        assertTrue(youtube.enabled(SPOTIFY))
    }

    @Test
    fun aSavedListComesBackAsItWas() {
        val saved =
            listOf(KUGOU, LRCLIB, YOUTUBE, SIMPMUSIC, BETTER_LYRICS, SPOTIFY, LRC_RED, NETEASE)
                .map { LyricsSourceSetting(it, enabled = it != LRCLIB) }
        assertEquals(saved, LyricsSourceOrder.read(LyricsSourceOrder.write(saved), "lrclib", spotifyOn = true))
        assertEquals("youtube", LyricsSourceOrder.mainProvider(saved))
    }

    @Test
    fun unknownNamesGoAndMissingSourcesJoinAtTheBottom() {
        val list = LyricsSourceOrder.read("gone:1,lrclib:0,lrclib:1,simpmusic:1", "simpmusic", spotifyOn = false)
        assertEquals(listOf(LRCLIB, SIMPMUSIC), list.take(2).map { it.source })
        assertFalse(list.enabled(LRCLIB))
        assertEquals(LyricsSource.entries.size, list.size)
        assertTrue(list.enabled(KUGOU))
        assertFalse(list.enabled(YOUTUBE))
    }

    @Test
    fun noMainProviderWhenAllFourAreOff() {
        assertNull(LyricsSourceOrder.mainProvider(listOf(LyricsSourceSetting(SIMPMUSIC, false), LyricsSourceSetting(KUGOU, true))))
    }
}
