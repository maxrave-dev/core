package org.simpmusic.lyrics.parser

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class WordTimedSourcesTest {
    @Test
    fun syllablesOfOneWordLightUpTogether() {
        val pieces = listOf(TimedPiece(1_000, "to"), TimedPiece(1_200, "ge"), TimedPiece(1_300, "ther "), TimedPiece(1_900, "now"))
        assertEquals("<00:01.00>together <00:01.90>now", pieces.toRichSyncWords())
    }

    @Test
    fun scriptsWithoutSpacesKeepATimePerPiece() {
        val pieces = listOf(TimedPiece(0, "空"), TimedPiece(500, "と"), TimedPiece(900, "海"))
        assertEquals("<00:00.00>空 <00:00.50>と <00:00.90>海", pieces.toRichSyncWords())
    }

    @Test
    fun ttmlJoinsSpansWithNothingBetweenThem() {
        val ttml =
            """<p begin="1.000" end="3.000"><span begin="1.000" end="1.200">sun</span><span begin="1.200" end="1.500">shine</span> """ +
                """<span begin="1.800" end="2.000">day</span></p>"""
        val lyrics = assertNotNull(parseTtmlLyrics(ttml).lyrics)
        assertEquals("RICH_SYNCED", lyrics.syncType)
        assertEquals("<00:01.00>sunshine <00:01.80>day", lyrics.lines?.single()?.words)
    }

    @Test
    fun kuGouFileLosesItsTitleAndCreditLines() {
        val file =
            parseKuGouText(
                """
                [ti:Paper Boat]
                [ar:Nobody]
                [0,900]<0,300,0>Paper <300,300,0>Boat <600,100,0>- <700,200,0>Nobody
                [900,500]<0,200,0>Lyrics <200,100,0>by：<300,200,0>Nobody
                [1400,100]<0,100,0>Nobody：
                [2000,900]<0,400,0>first <400,500,0>line
                [3000,900]<0,400,0>second <400,500,0>line
                [4000,900]<0,400,0>third <400,500,0>line
                [5000,900]<0,400,0>fourth <400,500,0>line
                """.trimIndent(),
            )
        assertEquals("Paper Boat", file.title)
        val lines = assertNotNull(file.lines.withoutCredits(listOf(file.title, file.artist)))
        assertEquals(listOf("first line", "second line", "third line", "fourth line"), lines.map { it.text })
        assertEquals("<00:02.00>first <00:02.40>line", lines.toLyrics("1", wordByWord = true).lyrics?.lines?.first()?.words)
    }

    @Test
    fun netEaseWordsKeepBracketsThatAreLyrics() {
        val line = parseNetEaseWords("[2000,900](2000,400,0)hey (2400,200,0)(ooh) (2600,300,0)you").single()
        assertEquals(listOf("hey ", "(ooh) ", "you"), line.pieces.map { it.text })
        assertEquals(listOf(2_000L, 2_400L, 2_600L), line.pieces.map { it.startMs })
    }

    @Test
    fun netEaseLinesReadEveryTimeForm() {
        val lines = parseNetEaseLines("[00:01.50]one\n[00:02.250][00:09.00]again\n[00:00.00-1]zero\n[00:12]whole")
        assertEquals(
            listOf(0L to "zero", 1_500L to "one", 2_250L to "again", 9_000L to "again", 12_000L to "whole"),
            lines.map { it.startMs to it.text },
        )
    }

    @Test
    fun anInstrumentalIsNotLyrics() {
        assertNull(parseNetEaseLines("[00:00.00] 作曲 : Nobody\n[00:05.00]纯音乐，请欣赏").withoutCredits())
    }

    @Test
    fun aFileThatIsNotKuGousIsRefused() {
        assertNull(parseKuGouFile("hello".encodeToByteArray()))
    }
}
