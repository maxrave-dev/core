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
 * Where the Japanese romanization dictionary stands on this device.
 *
 * Japanese is the one language whose romanizer needs a ~13 MB morphological dictionary, which is
 * no longer packaged inside the Android APK — it is fetched on demand: when the user turns Japanese
 * on, and again whenever Japanese is found selected with the pack missing (a reinstall that restored
 * a backup brings the selection back, not the pack). The other eleven languages never leave [READY]
 * territory conceptually and do not consult this state at all; platforms that still bundle the
 * dictionary (Desktop) report [READY] from the start.
 */
enum class RomanizationDictionaryState {
    /** No dictionary on disk yet — Japanese lines are left as they are, the existing null contract. */
    NOT_DOWNLOADED,

    /** A download is running right now — on Android, until the analyzer is built from it too. */
    DOWNLOADING,

    /** All dictionary files are present; the romanizer can build its analyzer. */
    READY,

    /**
     * The last download attempt failed. Selecting Japanese again in Settings retries at once;
     * opening lyrics, or the next song's lyrics, retries once 2 minutes have passed since the
     * failure — longer after several in a row. Nothing retries on a timer.
     */
    FAILED,
}
