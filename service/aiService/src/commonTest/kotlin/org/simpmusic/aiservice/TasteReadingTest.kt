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

package org.simpmusic.aiservice

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class TasteReadingTest {
    @Test
    fun bareObjectIsRead() {
        val reading = parseTasteReading("""{"headline": "Lãng tử rap Việt", "summary": "Câu một. Câu hai."}""")
        assertEquals("Lãng tử rap Việt", reading?.headline)
        assertEquals("Câu một. Câu hai.", reading?.summary)
    }

    @Test
    fun fencedObjectWithChatterIsRead() {
        val raw = "Here is the reading:\n```json\n{\"headline\": \"Night owl\", \"summary\": \"One. Two.\"}\n```\nEnjoy!"
        assertEquals("Night owl", parseTasteReading(raw)?.headline)
    }

    @Test
    fun trailingFullStopIsDropped() {
        assertEquals("Night owl", parseTasteReading("""{"headline": "Night owl.", "summary": "One. Two."}""")?.headline)
    }

    @Test
    fun missingSummaryIsRejected() {
        assertNull(parseTasteReading("""{"headline": "Night owl"}"""))
    }

    @Test
    fun answerWithoutObjectIsRejected() {
        assertNull(parseTasteReading("Sorry, I can't help with that."))
    }
}
