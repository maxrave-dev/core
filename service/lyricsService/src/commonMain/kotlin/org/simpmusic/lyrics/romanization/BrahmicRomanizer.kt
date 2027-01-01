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

package org.simpmusic.lyrics.romanization

/**
 * Bengali, Gujarati, Tamil, Telugu, Kannada and Malayalam → Latin.
 *
 * Unicode lays these blocks out alike: the letter for "ka" sits 0x15 into every one of them, its vowel
 * signs 0x3E and on, the sign that silences a vowel at 0x4D. So the letters live in one table by offset,
 * and each [Script] names only what it reads differently. As in [IndicRomanizer], a consonant carries a
 * vowel of its own that a vowel sign replaces and the silencer removes.
 */
internal object BrahmicRomanizer {
    fun bengali(line: String): String = romanize(line, BENGALI)

    fun gujarati(line: String): String = romanize(line, GUJARATI)

    fun tamil(line: String): String = romanize(line, TAMIL)

    fun telugu(line: String): String = romanize(line, TELUGU)

    fun kannada(line: String): String = romanize(line, KANNADA)

    fun malayalam(line: String): String = romanize(line, MALAYALAM)

    /** Where a consonant stands in its line, for the few whose sound depends on it. */
    private class Place(
        private val line: String,
        private val index: Int,
        private val start: Int,
    ) {
        private fun offsetAt(i: Int): Int? = line.getOrNull(i)?.let { it.code - start }?.takeIf { it in 0..0x7F }

        /** The consonant this one is joined to, when that one's vowel is silenced. */
        val joinedTo: Int? get() = if (offsetAt(index - 1) == SILENCER) offsetAt(index - 2) else null
        val silenced: Boolean get() = offsetAt(index + 1) == SILENCER
        val joins: Int? get() = if (silenced) offsetAt(index + 2) else null
        val startsWord: Boolean get() = offsetAt(index - 1) == null

        /** Nothing of the word follows [last], the last character read as part of this consonant. */
        fun endsWord(last: Int): Boolean = offsetAt(last + 1) == null
    }

    private class Script(
        val start: Int,
        val ownVowel: String = "a",
        /** In these languages a word's last consonant is sung without its vowel unless it is a cluster. */
        val silentEnd: Boolean = false,
        /** A silenced consonant at the end of a word still gets this short vowel. */
        val silencedEnd: String = "",
        val consonants: Map<Int, String> = emptyMap(),
        val vowels: Map<Int, String> = emptyMap(),
        val vowelSigns: Map<Int, String> = emptyMap(),
        /** Letters with a dot below. */
        val dotted: Map<Int, String> = emptyMap(),
        /** Letters that are a consonant with no vowel at all. */
        val bare: Map<Int, String> = emptyMap(),
        /** The nasal dot; null reads it by what follows. */
        val nasalDot: String? = null,
        val byPlace: (offset: Int, place: Place) -> String? = { _, _ -> null },
    )

    /** [text] with each vowel sign as one character. Unicode also lets one be written as its two halves. */
    private fun joinSigns(
        text: String,
        start: Int,
    ): String {
        val out = StringBuilder(text.length)
        text.forEach { char ->
            val whole = out.lastOrNull()?.let { SPLIT_SIGNS[(it.code - start) to (char.code - start)] }
            if (whole == null) out.append(char) else out[out.lastIndex] = (start + whole).toChar()
        }
        return out.toString()
    }

    private fun romanize(
        text: String,
        script: Script,
    ): String {
        val line = joinSigns(text, script.start)
        val out = StringBuilder()
        var index = 0
        while (index < line.length) {
            val char = line[index]
            val offset = char.code - script.start
            if (offset !in 0..0x7F) {
                out.append(char)
                index++
                continue
            }
            val bare = script.bare[offset]
            val consonant = script.consonants[offset] ?: CONSONANTS[offset]
            when {
                bare != null -> out.append(bare)

                consonant != null -> {
                    val place = Place(line, index, script.start)
                    val dotted = line.getOrNull(index + 1)?.code == script.start + DOT_BELOW
                    out.append(if (dotted) script.dotted[offset] ?: consonant else script.byPlace(offset, place) ?: consonant)
                    if (dotted) index++
                    val next = line.getOrNull(index + 1)?.let { it.code - script.start }
                    val sign = next?.let { script.vowelSigns[it] ?: VOWEL_SIGNS[it] }
                    when {
                        next == SILENCER -> {
                            index++
                            if (place.endsWord(index)) out.append(script.silencedEnd)
                        }

                        sign != null -> {
                            out.append(sign)
                            index++
                        }

                        script.silentEnd && place.endsWord(index) && !place.startsWord && place.joinedTo == null -> Unit

                        else -> out.append(script.ownVowel)
                    }
                }

                offset == NASAL_DOT ->
                    out.append(
                        script.nasalDot ?: run {
                            val next = line.getOrNull(index + 1)?.let { it.code - script.start }
                            if (next == null || next !in 0..0x7F || next in LIP_SOUNDS) "m" else "n"
                        },
                    )

                offset == NASAL_SIGN -> out.append("n")
                offset == BREATH_SIGN -> out.append("h")
                offset in DIGITS -> out.append(offset - DIGITS.first)
                else -> out.append(script.vowels[offset] ?: VOWELS[offset] ?: char)
            }
            index++
        }
        return out.toString()
    }

    private const val NASAL_SIGN = 0x01
    private const val NASAL_DOT = 0x02
    private const val BREATH_SIGN = 0x03
    private const val DOT_BELOW = 0x3C
    private const val SILENCER = 0x4D
    private val DIGITS = 0x66..0x6F

    /** pa to ma, before which the nasal dot is an m. */
    private val LIP_SOUNDS = 0x2A..0x2E

    private val CONSONANTS =
        mapOf(
            0x15 to "k", 0x16 to "kh", 0x17 to "g", 0x18 to "gh", 0x19 to "n",
            0x1A to "ch", 0x1B to "chh", 0x1C to "j", 0x1D to "jh", 0x1E to "n",
            0x1F to "t", 0x20 to "th", 0x21 to "d", 0x22 to "dh", 0x23 to "n",
            0x24 to "t", 0x25 to "th", 0x26 to "d", 0x27 to "dh", 0x28 to "n", 0x29 to "n",
            0x2A to "p", 0x2B to "ph", 0x2C to "b", 0x2D to "bh", 0x2E to "m",
            0x2F to "y", 0x30 to "r", 0x31 to "r", 0x32 to "l", 0x33 to "l", 0x34 to "zh",
            0x35 to "v", 0x36 to "sh", 0x37 to "sh", 0x38 to "s", 0x39 to "h",
        )

    private val VOWELS =
        mapOf(
            0x05 to "a", 0x06 to "aa", 0x07 to "i", 0x08 to "ee", 0x09 to "u", 0x0A to "oo", 0x0B to "ri",
            0x0D to "e", 0x0E to "e", 0x0F to "e", 0x10 to "ai", 0x11 to "o", 0x12 to "o", 0x13 to "o", 0x14 to "au",
        )

    private val VOWEL_SIGNS =
        mapOf(
            0x3E to "aa", 0x3F to "i", 0x40 to "ee", 0x41 to "u", 0x42 to "oo", 0x43 to "ri",
            0x45 to "e", 0x46 to "e", 0x47 to "e", 0x48 to "ai", 0x49 to "o", 0x4A to "o", 0x4B to "o", 0x4C to "au",
        )

    /** The halves of a vowel sign (and of the Tamil letter au), and the whole: Unicode's own decompositions. */
    private val SPLIT_SIGNS =
        mapOf(
            (0x47 to 0x3E) to 0x4B, (0x47 to 0x57) to 0x4C, (0x46 to 0x3E) to 0x4A, (0x46 to 0x57) to 0x4C,
            (0x12 to 0x57) to 0x14, (0x46 to 0x56) to 0x48, (0x46 to 0x55) to 0x47, (0x46 to 0x42) to 0x4A,
            (0x4A to 0x55) to 0x4B, (0x3F to 0x55) to 0x40,
        )

    // As Bengali is usually written in Latin ("ami tomake bhalobashi"): long vowels are not doubled and
    // all three s letters are sung sh.
    private val BENGALI =
        Script(
            start = 0x0980,
            ownVowel = "o",
            silentEnd = true,
            consonants = mapOf(0x19 to "ng", 0x2F to "j", 0x38 to "sh", 0x5C to "r", 0x5D to "rh", 0x5F to "y"),
            vowels = mapOf(0x06 to "a", 0x08 to "i", 0x0A to "u", 0x10 to "oi", 0x14 to "ou"),
            vowelSigns = mapOf(0x3E to "a", 0x40 to "i", 0x42 to "u", 0x48 to "oi", 0x4C to "ou"),
            dotted = mapOf(0x21 to "r", 0x22 to "rh", 0x2F to "y"),
            bare = mapOf(0x4E to "t"),
            nasalDot = "ng",
            byPlace = { offset, place -> if (offset == 0x2F && place.joinedTo != null) "y" else null },
        )

    private val GUJARATI = Script(start = 0x0A80, silentEnd = true)

    // Tamil has one letter for k and g, one for t and d, and so on: doubled or at the start of a word it is
    // the hard sound, between vowels and after a nasal the soft one.
    private val TAMIL =
        Script(
            start = 0x0B80,
            consonants = mapOf(0x1A to "s", 0x24 to "th"),
            byPlace = { offset, place ->
                val before = place.joinedTo
                val nasalBefore = before == 0x19 || before == 0x1E || before == 0x23 || before == 0x28 || before == 0x29 || before == 0x2E
                val doubled = before == offset || place.joins == offset
                val soft = !place.startsWord && !doubled && !place.silenced && (before == null || nasalBefore)
                when (offset) {
                    0x15 -> if (soft) "g" else null
                    0x1A -> if (place.joins == 0x1A) "c" else if (doubled) "ch" else if (nasalBefore) "j" else null
                    0x1F -> if (soft) "d" else null
                    0x24 -> if (place.joins == 0x24) "t" else if (soft) "dh" else null
                    0x2A -> if (soft) "b" else null
                    0x31 -> if (place.joins == 0x31) "t" else if (before == 0x29) "dr" else null
                    else -> null
                }
            },
        )

    private val TELUGU = Script(start = 0x0C00)

    private val KANNADA = Script(start = 0x0C80)

    private val MALAYALAM =
        Script(
            start = 0x0D00,
            silencedEnd = "u",
            consonants = mapOf(0x24 to "th"),
            bare = mapOf(0x7A to "n", 0x7B to "n", 0x7C to "r", 0x7D to "l", 0x7E to "l", 0x7F to "k"),
            // The rolled r is a t when doubled (kaattu) or after n (ente).
            byPlace = { offset, place ->
                when (offset) {
                    0x24 -> if (place.joins == 0x24) "t" else null
                    0x31 -> if (place.joins == 0x31 || place.joinedTo == 0x31 || place.joinedTo == 0x28) "t" else null
                    else -> null
                }
            },
        )
}
