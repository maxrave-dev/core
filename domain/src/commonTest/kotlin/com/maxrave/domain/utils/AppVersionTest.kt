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

package com.maxrave.domain.utils

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class AppVersionTest {
    @Test
    fun `an older version is behind, compared by number`() {
        assertTrue(isVersionBehind("2.9.0", "2.10.0"))
        assertTrue(isVersionBehind("2.10.0", "2.10.1"))
        assertTrue(isVersionBehind("2.10", "2.10.1"))
    }

    @Test
    fun `the same or a newer version is not`() {
        assertFalse(isVersionBehind("2.10.0", "2.10.0"))
        assertFalse(isVersionBehind("2.10.0-dev", "2.10.0"))
        assertFalse(isVersionBehind("2.11.0", "2.10.9"))
    }

    @Test
    fun `a hotfix has the same numbers and still counts`() {
        assertTrue(isVersionBehind("2.10.0", "2.10.0-hf"))
        assertFalse(isVersionBehind("2.10.0-hf", "2.10.0-hf"))
        assertFalse(isVersionBehind("2.10.0-hf-dev", "2.10.0-hf"))
    }

    @Test
    fun `an unknown version never locks the watch`() {
        assertFalse(isVersionBehind("", "2.10.0"))
        assertFalse(isVersionBehind("2.10.0", ""))
    }
}
