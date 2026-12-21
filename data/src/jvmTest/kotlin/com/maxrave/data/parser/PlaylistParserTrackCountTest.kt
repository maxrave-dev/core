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

package com.maxrave.data.parser

import kotlin.test.Test
import kotlin.test.assertEquals

class PlaylistParserTrackCountTest {
    @Test
    fun parsesLargeTrackCountsWithThousandsSeparators() {
        assertEquals(4000, parseTrackCountFromSubtitle(listOf("4,000 songs", " • ", "12 hours")))
        assertEquals(4000, parseTrackCountFromSubtitle(listOf("4.000 músicas", " • ", "12 horas")))
        assertEquals(1234, parseTrackCountFromSubtitle(listOf("1 234 titres", " • ", "5 heures")))
        assertEquals(1234, parseTrackCountFromSubtitle(listOf("1\u202F234 titres")))
        assertEquals(1234, parseTrackCountFromSubtitle(listOf("1\u00A0234 titres")))
        assertEquals(1234567, parseTrackCountFromSubtitle(listOf("1.234.567 bản nhạc")))
        assertEquals(101, parseTrackCountFromSubtitle(listOf("101 songs", " • ", "6 hours")))
        assertEquals(1500, parseTrackCountFromSubtitle(listOf("10K views", " • ", "1,500 tracks", " • ", "3 hours")))
        assertEquals(1500, parseTrackCountFromSubtitle(listOf(null, " • ", "1,500 tracks", " • ", "3 hours")))
        assertEquals(0, parseTrackCountFromSubtitle(null))
        assertEquals(0, parseTrackCountFromSubtitle(emptyList()))
    }

    @Test
    fun expandsCompactCountsWithoutRounding() {
        assertEquals(1200, parseTrackCountFromSubtitle(listOf("1.2K tracks")))
        assertEquals(1200, parseTrackCountFromSubtitle(listOf("1,2 k bản nhạc")))
        assertEquals(2500000, parseTrackCountFromSubtitle(listOf("2.5m songs")))
        assertEquals(1000000000, parseTrackCountFromSubtitle(listOf("1B")))
        assertEquals(Int.MAX_VALUE, parseTrackCountFromSubtitle(listOf("2,147483647b tracks")))
    }

    @Test
    fun invalidOrUnrepresentableCountsUseTheExistingFallback() {
        for (text in listOf("", "1,58 tracks", "1.23.456 tracks", "1,234.567 tracks", "1.2KB", "0.0001K", "3B", "-12 tracks")) {
            assertEquals(0, parseTrackCountFromSubtitle(listOf(text)), text)
        }
    }
}
