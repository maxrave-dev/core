package org.simpmusic.lyrics.romanization

import com.maxrave.domain.data.model.lyrics.RomanizationLanguage
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class BrahmicRomanizerTest {
    @Test
    fun bengaliDropsTheLastVowelOfAWordButNotOfACluster() {
        assertEquals("ami tomake bhalobashi", BrahmicRomanizer.bengali("আমি তোমাকে ভালোবাসি"))
        assertEquals("amar shonar bangla", BrahmicRomanizer.bengali("আমার সোনার বাংলা"))
        assertEquals("shotyo", BrahmicRomanizer.bengali("সত্য"))
    }

    @Test
    fun gujaratiReadsItsOwnBlock() {
        assertEquals("maaraa dil", BrahmicRomanizer.gujarati("મારા દિલ"))
    }

    @Test
    fun tamilSoundsFollowTheirPlaceInTheWord() {
        assertEquals("pakkam", BrahmicRomanizer.tamil("பக்கம்"))
        assertEquals("ange", BrahmicRomanizer.tamil("அங்கே"))
        assertEquals("kaadhal", BrahmicRomanizer.tamil("காதல்"))
        assertEquals("endru", BrahmicRomanizer.tamil("என்று"))
        assertEquals("kaatru", BrahmicRomanizer.tamil("காற்று"))
        assertEquals("thamizh", BrahmicRomanizer.tamil("தமிழ்"))
    }

    @Test
    fun aVowelSignWrittenAsTwoHalvesReadsAsTheWhole() {
        assertEquals("kodu", BrahmicRomanizer.tamil("\u0B95\u0BCA\u0B9F\u0BC1"))
        assertEquals("kodu", BrahmicRomanizer.tamil("\u0B95\u0BC6\u0BBE\u0B9F\u0BC1"))
        // Kannada's long o comes in three.
        assertEquals(BrahmicRomanizer.kannada("\u0C95\u0CCB"), BrahmicRomanizer.kannada("\u0C95\u0CC6\u0CC2\u0CD5"))
    }

    @Test
    fun nasalDotIsAnMAtTheEndOfAWord() {
        assertEquals("santosham", BrahmicRomanizer.telugu("సంతోషం"))
        assertEquals("sangeeta", BrahmicRomanizer.kannada("ಸಂಗೀತ"))
    }

    @Test
    fun malayalamEndsASilencedLetterWithAShortVowel() {
        assertEquals("athu", BrahmicRomanizer.malayalam("അത്"))
        assertEquals("avan", BrahmicRomanizer.malayalam("അവൻ"))
        assertEquals("ente", BrahmicRomanizer.malayalam("എന്റെ"))
        assertEquals("kaattu", BrahmicRomanizer.malayalam("കാറ്റ്"))
    }

    @Test
    fun greekReadsPairsOfVowelsTogether() {
        assertEquals("S' agapo", GreekRomanizer.romanize("Σ' αγαπώ"))
        assertEquals("ouranos", GreekRomanizer.romanize("ουρανός"))
        assertEquals("efcharisto", GreekRomanizer.romanize("ευχαριστώ"))
        assertEquals("avrio", GreekRomanizer.romanize("αύριο"))
        assertEquals("bouzouki", GreekRomanizer.romanize("μπουζούκι"))
    }

    @Test
    fun georgianMarksTheCatchInTheThroat() {
        assertEquals("sakartvelo", GeorgianRomanizer.romanize("საქართველო"))
        assertEquals("k'argi", GeorgianRomanizer.romanize("კარგი"))
    }

    @Test
    fun aLineIsReadOnlyWhenItsLanguageIsOn() {
        assertEquals("unnai", LyricsRomanizer.romanize("உன்னை", setOf(RomanizationLanguage.TAMIL)))
        assertNull(LyricsRomanizer.romanize("உன்னை", setOf(RomanizationLanguage.TELUGU)))
        assertNull(LyricsRomanizer.romanize("Hello", setOf(RomanizationLanguage.TAMIL)))
    }
}
