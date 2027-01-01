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
 * Desktop still ships the dictionary on the classpath — a desktop install is not an APK anyone is
 * counting megabytes on — so the pack is ready from the first frame and there is never anything
 * to download. [PlatformRomanizer]'s jvm actual keeps building the plain classpath `Tokenizer`.
 */
actual object RomanizationDictionaryPack {
    actual fun configure(directoryPath: String) {
        // Nothing to point anywhere: the dictionary is inside the jar.
    }

    actual fun isReady(): Boolean = true

    actual suspend fun download(): Result<Unit> = Result.success(Unit)
}
