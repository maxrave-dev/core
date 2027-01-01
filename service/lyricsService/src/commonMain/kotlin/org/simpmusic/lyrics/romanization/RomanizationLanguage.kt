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

import com.maxrave.domain.data.model.lyrics.RomanizationLanguage

/**
 * What a single line is written in. Detected per LINE rather than per song, because a lyric sheet
 * routinely mixes an original line with an English one, and romanizing the English half produces
 * nonsense.
 */
internal enum class LineScript {
    LATIN,
    JAPANESE,
    HANGUL,
    HAN,
    DEVANAGARI,
    GURMUKHI,
    CYRILLIC,
    BENGALI,
    GUJARATI,
    TAMIL,
    TELUGU,
    KANNADA,
    MALAYALAM,
    GREEK,
    GEORGIAN,
}

private const val HIRAGANA_START = '぀'
private const val HIRAGANA_END = 'ゟ'
private const val KATAKANA_START = '゠'
private const val KATAKANA_END = 'ヿ'
private const val HAN_START = '一'
private const val HAN_END = '鿿'
private const val HANGUL_SYLLABLE_START = '가'
private const val HANGUL_SYLLABLE_END = '힣'
private const val HANGUL_JAMO_START = 'ᄀ'
private const val HANGUL_JAMO_END = 'ᇿ'
private const val DEVANAGARI_START = 'ऀ'
private const val DEVANAGARI_END = 'ॿ'
private const val GURMUKHI_START = '਀'
private const val GURMUKHI_END = '੿'
private const val CYRILLIC_START = 'Ѐ'
private const val CYRILLIC_END = 'ӿ'

internal fun Char.isKana(): Boolean =
    this in HIRAGANA_START..HIRAGANA_END || this in KATAKANA_START..KATAKANA_END

internal fun Char.isHan(): Boolean = this in HAN_START..HAN_END

internal fun Char.isHangul(): Boolean =
    this in HANGUL_SYLLABLE_START..HANGUL_SYLLABLE_END || this in HANGUL_JAMO_START..HANGUL_JAMO_END

internal fun Char.isDevanagari(): Boolean = this in DEVANAGARI_START..DEVANAGARI_END

internal fun Char.isGurmukhi(): Boolean = this in GURMUKHI_START..GURMUKHI_END

internal fun Char.isCyrillic(): Boolean = this in CYRILLIC_START..CYRILLIC_END

/** Scripts that belong to one language each, so one letter is enough to name it. */
private val SINGLE_LANGUAGE_SCRIPTS =
    listOf(
        LineScript.BENGALI to listOf('\u0980'..'\u09FF'),
        LineScript.GUJARATI to listOf('\u0A80'..'\u0AFF'),
        LineScript.TAMIL to listOf('\u0B80'..'\u0BFF'),
        LineScript.TELUGU to listOf('\u0C00'..'\u0C7F'),
        LineScript.KANNADA to listOf('\u0C80'..'\u0CFF'),
        LineScript.MALAYALAM to listOf('\u0D00'..'\u0D7F'),
        LineScript.GREEK to listOf('\u0370'..'\u03FF'),
        LineScript.GEORGIAN to listOf('\u10A0'..'\u10FF', '\u1C90'..'\u1CBF'),
    )

/**
 * The script [line] is predominantly written in.
 *
 * Kana wins over Han outright rather than by count: a Japanese line is mostly kanji with a few
 * kana particles, so counting characters would call it Chinese. One kana anywhere is proof the
 * line is Japanese, and Chinese never contains any.
 */
internal fun detectScript(line: String): LineScript {
    if (line.any { it.isKana() }) return LineScript.JAPANESE
    if (line.any { it.isHangul() }) return LineScript.HANGUL
    if (line.any { it.isDevanagari() }) return LineScript.DEVANAGARI
    if (line.any { it.isGurmukhi() }) return LineScript.GURMUKHI
    if (line.any { it.isCyrillic() }) return LineScript.CYRILLIC
    if (line.any { it.isHan() }) return LineScript.HAN
    SINGLE_LANGUAGE_SCRIPTS.forEach { (script, ranges) ->
        if (line.any { char -> ranges.any { char in it } }) return script
    }
    return LineScript.LATIN
}

/**
 * Which Cyrillic language a line is in.
 *
 * Unicode cannot answer this — all seven share one block — so the guess is made from the letters
 * each language has that the others do not, and falls back to Russian, which is both the most
 * common and the one whose alphabet is a subset of the rest.
 *
 * Only consulted when the user has enabled MORE THAN ONE Cyrillic language; with exactly one
 * enabled, that choice is the answer and no guessing happens at all.
 */
internal fun guessCyrillicLanguage(
    line: String,
    enabled: Set<RomanizationLanguage>,
): RomanizationLanguage? {
    val cyrillicEnabled = enabled.filter { it in CYRILLIC_LANGUAGES }
    if (cyrillicEnabled.isEmpty()) return null
    if (cyrillicEnabled.size == 1) return cyrillicEnabled.single()

    // Ordered most-distinctive first. Serbian and Macedonian share ј/љ/њ/џ, so the letters unique
    // to Macedonian (ѓ ќ ѕ) are tested before the pair they have in common.
    val distinctive =
        listOf(
            RomanizationLanguage.MACEDONIAN to "ѓќѕ",
            RomanizationLanguage.SERBIAN to "ђћџљњј",
            RomanizationLanguage.KYRGYZ to "ңөү",
            RomanizationLanguage.BELARUSIAN to "ўі",
            RomanizationLanguage.UKRAINIAN to "їєґ",
        )
    for ((language, markers) in distinctive) {
        if (language in cyrillicEnabled && line.any { it.lowercaseChar() in markers }) return language
    }
    return RomanizationLanguage.RUSSIAN.takeIf { it in cyrillicEnabled } ?: cyrillicEnabled.first()
}

internal val CYRILLIC_LANGUAGES =
    setOf(
        RomanizationLanguage.RUSSIAN,
        RomanizationLanguage.UKRAINIAN,
        RomanizationLanguage.SERBIAN,
        RomanizationLanguage.BULGARIAN,
        RomanizationLanguage.BELARUSIAN,
        RomanizationLanguage.KYRGYZ,
        RomanizationLanguage.MACEDONIAN,
    )
