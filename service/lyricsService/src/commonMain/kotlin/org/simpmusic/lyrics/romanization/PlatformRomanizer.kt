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
 * The two scripts that cannot be transliterated by rule, and therefore need a platform library.
 *
 * Everything else in this package is arithmetic or a table and lives in commonMain. These two are
 * different in kind:
 *
 *  - **Japanese** — a kanji's reading depends on the words around it (生 is *nama*, *sei*, *i* or
 *    *u* depending on context), so this needs a morphological analyzer, not a lookup.
 *  - **Chinese** — heteronyms need the surrounding WORD to disambiguate (行 is *xíng* or *háng*),
 *    which a per-character table cannot see.
 *
 * Both return null when the platform has no implementation, and null means "leave the line as it
 * is" rather than "error". That is what lets iOS compile with no library at all.
 */
internal expect object PlatformRomanizer {
    /** Kanji and kana → romaji, or null where no analyzer is available. */
    fun japanese(line: String): String?

    /** Hanzi → pinyin, or null where no lexicon is available. */
    fun chinese(line: String): String?
}
