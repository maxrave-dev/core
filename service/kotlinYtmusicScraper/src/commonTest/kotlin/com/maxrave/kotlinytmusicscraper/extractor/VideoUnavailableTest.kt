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

package com.maxrave.kotlinytmusicscraper.extractor

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class VideoUnavailableTest {
    @Test
    fun reasonsNamingTheVideoAsGone() {
        assertTrue(namesVideoAsGone("Video unavailable"))
        assertTrue(namesVideoAsGone("This video is not available"))
        assertTrue(namesVideoAsGone("This video is unavailable"))
        assertTrue(namesVideoAsGone("This video has been removed by the uploader"))
        assertTrue(namesVideoAsGone("Got error: \"This video is not available\""))
    }

    @Test
    fun refusalsAimedAtTheClientOrSession() {
        assertFalse(namesVideoAsGone("The page needs to be reloaded."))
        assertFalse(namesVideoAsGone("This content is not available on this app."))
        assertFalse(namesVideoAsGone("Video unavailable. Please try again later."))
        assertFalse(namesVideoAsGone("Sign in to confirm you're not a bot"))
        assertFalse(namesVideoAsGone(""))
        assertFalse(namesVideoAsGone(null))
    }

    @Test
    fun translatedReasonsAreNotRead() {
        // The reason must be asked for in English first: a translation is never matched.
        assertFalse(namesVideoAsGone("Video non disponibile"))
        assertFalse(namesVideoAsGone("Video không khả dụng"))
    }
}
