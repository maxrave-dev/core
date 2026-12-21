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

/**
 * The languages whose lyrics can be shown in Latin script.
 *
 * The list is of LANGUAGES, not scripts, and the difference is why each entry exists separately:
 * seven of them are written in Cyrillic and share one alphabet while romanizing it differently —
 * Ukrainian `и` is `y` where Russian `и` is `i`; Macedonian keeps Serbian's `ј` but adds `ѓ`/`ќ`.
 * A single "Cyrillic" entry would be wrong for six of the seven.
 *
 * Lives in `domain` rather than beside the romanizers in `lyricsService`, because both sides need
 * it and they cannot see each other: `data` depends on `lyricsService` with `implementation`, so
 * the dependency stops there and never reaches `composeApp` — which is exactly the layering rule
 * working as intended. Anything the UI and a service must BOTH name belongs here.
 */
enum class RomanizationLanguage {
    JAPANESE,
    KOREAN,
    CHINESE,
    HINDI,
    PUNJABI,
    RUSSIAN,
    UKRAINIAN,
    SERBIAN,
    BULGARIAN,
    BELARUSIAN,
    KYRGYZ,
    MACEDONIAN,
    BENGALI,
    GUJARATI,
    TAMIL,
    TELUGU,
    KANNADA,
    MALAYALAM,
    GREEK,
    GEORGIAN,
    ;

    companion object {
        /**
         * Parses the stored preference — a comma-separated list of [name]s.
         *
         * Unknown entries are DROPPED rather than throwing: a preference file can outlive the
         * build that wrote it (a backup restored onto an older version, a language removed later),
         * and one stale token must not take the whole setting down with it.
         */
        fun parse(stored: String): Set<RomanizationLanguage> =
            stored
                .split(',')
                .mapNotNull { token ->
                    val trimmed = token.trim()
                    entries.firstOrNull { it.name == trimmed }
                }.toSet()
    }
}
