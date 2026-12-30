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
import kotlin.test.assertFails

class LookupTest {
    @Test
    fun `the documentation is read from an event and from a plain answer`() {
        val answer = """{"result":{"content":[{"type":"text","text":"## Sleep timer"},{"type":"text","text":"Open the menu"}]},"jsonrpc":"2.0","id":1}"""
        assertEquals("## Sleep timer\nOpen the menu", parseDocsAnswer("event: message\ndata: $answer\n\n"))
        assertEquals("## Sleep timer\nOpen the menu", parseDocsAnswer(answer))
    }

    @Test
    fun `an error of the documentation is no answer`() {
        assertFails { parseDocsAnswer("""{"jsonrpc":"2.0","id":1,"error":{"code":-32602,"message":"No such tool"}}""") }
        assertFails { parseDocsAnswer("""{"jsonrpc":"2.0","id":1,"result":{"isError":true,"content":[{"type":"text","text":"No such page"}]}}""") }
    }

    @Test
    fun `pages of the web come with what in them goes with the question`() {
        val pages =
            parseWebPages(
                """{"requestId":"1","results":[
                {"title":"Exposed","url":"https://a.example/1","publishedDate":"2019-05-03T00:00:00.000Z","author":null,"highlights":["Out now", " "]},
                {"title":null,"url":"https://a.example/2"},
                {"title":"No address"}]}""",
            )
        assertEquals(
            listOf(
                WebPage("Exposed", "https://a.example/1", "2019-05-03", listOf("Out now")),
                WebPage("https://a.example/2", "https://a.example/2", null, emptyList()),
            ),
            pages,
        )
        assertEquals(emptyList(), parseWebPages("{}"))
    }
}
