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
