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
