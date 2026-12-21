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

/** Greek → Latin by ELOT 743, the system on Greek road signs and passports. */
internal object GreekRomanizer {
    fun romanize(line: String): String {
        val out = StringBuilder()
        var index = 0
        while (index < line.length) {
            val char = line[index]
            val letter = char.lowercaseChar()
            val next = line.getOrNull(index + 1)?.lowercaseChar()
            val pair =
                when {
                    letter in "αεη" && (next == 'υ' || next == 'ύ') -> {
                        val after = line.getOrNull(index + 2)?.lowercaseChar()
                        val voiceless = after == null || !after.isLetter() || after in "θκξπσςτφχψ"
                        LETTERS.getValue(letter) + if (voiceless) "f" else "v"
                    }

                    letter == 'ο' && (next == 'υ' || next == 'ύ') -> "ou"
                    letter == 'γ' && next == 'γ' -> "ng"
                    letter == 'γ' && next == 'ξ' -> "nx"
                    letter == 'γ' && next == 'χ' -> "nch"
                    letter == 'μ' && next == 'π' && line.getOrNull(index - 1)?.isLetter() != true -> "b"
                    else -> null
                }
            val latin = pair ?: LETTERS[letter]
            when {
                latin == null -> out.append(char)
                char.isUpperCase() -> out.append(latin.replaceFirstChar { it.uppercaseChar() })
                else -> out.append(latin)
            }
            index += if (pair != null) 2 else 1
        }
        return out.toString()
    }

    private val LETTERS =
        mapOf(
            'α' to "a", 'ά' to "a", 'β' to "v", 'γ' to "g", 'δ' to "d", 'ε' to "e", 'έ' to "e", 'ζ' to "z",
            'η' to "i", 'ή' to "i", 'θ' to "th", 'ι' to "i", 'ί' to "i", 'ϊ' to "i", 'ΐ' to "i", 'κ' to "k",
            'λ' to "l", 'μ' to "m", 'ν' to "n", 'ξ' to "x", 'ο' to "o", 'ό' to "o", 'π' to "p", 'ρ' to "r",
            'σ' to "s", 'ς' to "s", 'τ' to "t", 'υ' to "y", 'ύ' to "y", 'ϋ' to "y", 'ΰ' to "y", 'φ' to "f",
            'χ' to "ch", 'ψ' to "ps", 'ω' to "o", 'ώ' to "o",
        )
}

/** Georgian → Latin by the national system; the apostrophe marks the sounds made with a catch in the throat. */
internal object GeorgianRomanizer {
    fun romanize(line: String): String =
        buildString {
            line.forEach { char ->
                // Capitals (Mtavruli) are the same 33 letters in a block of their own.
                val letter = if (char in 'Ა'..'Ჰ') char - CAPITALS_OFFSET else char
                append(LETTERS[letter] ?: char)
            }
        }

    private const val CAPITALS_OFFSET = 0x1C90 - 0x10D0

    private val LETTERS =
        mapOf(
            'ა' to "a", 'ბ' to "b", 'გ' to "g", 'დ' to "d", 'ე' to "e", 'ვ' to "v", 'ზ' to "z", 'თ' to "t",
            'ი' to "i", 'კ' to "k'", 'ლ' to "l", 'მ' to "m", 'ნ' to "n", 'ო' to "o", 'პ' to "p'", 'ჟ' to "zh",
            'რ' to "r", 'ს' to "s", 'ტ' to "t'", 'უ' to "u", 'ფ' to "p", 'ქ' to "k", 'ღ' to "gh", 'ყ' to "q'",
            'შ' to "sh", 'ჩ' to "ch", 'ც' to "ts", 'ძ' to "dz", 'წ' to "ts'", 'ჭ' to "ch'", 'ხ' to "kh", 'ჯ' to "j",
            'ჰ' to "h",
        )
}
