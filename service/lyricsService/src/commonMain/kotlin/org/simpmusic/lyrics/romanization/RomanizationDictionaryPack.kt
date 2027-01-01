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
 * The Japanese analyzer's dictionary pack, on platforms where it is not part of the app.
 *
 * kuromoji's ipadic dictionary is ~13 MB of `.bin` resources. On Android those are excluded from
 * the APK and fetched once, on demand; on Desktop they still ship on the classpath, and iOS has no
 * analyzer at all — both of those answer [isReady] with true so nothing upstream ever asks them to
 * download. Same expect/actual shape as [PlatformRomanizer], which is this module's existing way
 * of splitting the two platform-bound romanizers from the ten pure-Kotlin ones.
 */
expect object RomanizationDictionaryPack {
    /**
     * Tells the pack where its files live (or should be installed). Android reads and writes
     * `<directoryPath>` — everyone else ignores it. Must be called before [isReady] or [download]
     * mean anything on Android; the repository in `data` does so from its own constructor, which
     * is the only path to the romanizer, so no romanize call can precede it.
     */
    fun configure(directoryPath: String)

    /** True when the Japanese romanizer can run — every dictionary file present, or bundled. */
    fun isReady(): Boolean

    /**
     * Download, verify and install the dictionary. Success when [isReady] was already true.
     * Never throws — failures come back inside the [Result]. On Android it also builds the
     * analyzer before returning, so whoever announces the pack ready next does not hand that cost
     * to the UI thread.
     */
    suspend fun download(): Result<Unit>
}
