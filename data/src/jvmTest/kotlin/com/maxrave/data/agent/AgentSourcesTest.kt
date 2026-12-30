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

package com.maxrave.data.agent

import com.maxrave.data.aitools.ToolArguments
import com.maxrave.data.aitools.ToolFailure
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.simpmusic.aiservice.LookupFailure

class AgentSourcesTest {
    private val page =
        """
        # Playback

        <ScreenshotNote src="a.webp">
          The queue
        </ScreenshotNote>

        ## Sleep timer [#sleep-timer]

        | Setting      | What it does             |
        | ------------ | ------------------------ |
        | End of queue | Stops after the last one |

        ### Crossfade [#crossfade]

        ${"One song goes over into the next. ".repeat(40)}

        ## Radio [#radio]

        ${"Songs like this one. ".repeat(40)}
        """.trimIndent()

    private fun arguments(vararg values: Pair<String, String>) = ToolArguments(JsonObject(values.toMap().mapValues { JsonPrimitive(it.value) }))

    @Test
    fun `a short page comes whole, without what only the site makes use of`() {
        val whole = excerpt(page, "sleep timer", 10_000)
        assertFalse("ScreenshotNote" in whole || "[#" in whole)
        assertTrue("| Setting | What it does |\n| --- | --- |" in whole)
    }

    @Test
    fun `of a long page only the parts about the question come, and the names of the others`() {
        val part = excerpt(page, "how to stop with a sleep timer", 1_000)
        assertTrue(part.startsWith("## Sleep timer\n"))
        assertTrue(part.endsWith("Other parts of this page: Crossfade; Radio"))
        assertEquals("Other parts of this page: Sleep timer; Crossfade; Radio", excerpt(page, "equalizer", 1_000))
    }

    @Test
    fun `a page is asked for once`() =
        runBlocking {
            var asked = 0
            val sources = AgentSources(docs = { _, _ -> page.also { asked++ } }, web = { _, _ -> emptyList() }, flowOf(""))
            repeat(2) { sources.readHelp(arguments("url" to "/docs/guide/a", "about" to "radio")) }
            assertEquals(1, asked)
        }

    @Test
    fun `what went wrong is said so that the user can do something about it`() =
        runBlocking {
            for ((status, says) in listOf(401 to "refused", 402 to "used up", 429 to "too often", null to "right now")) {
                val sources = AgentSources(docs = { _, _ -> throw LookupFailure(null) }, web = { _, _ -> throw LookupFailure(status) }, flowOf("key"))
                val failure = assertFailsWith<ToolFailure> { sources.searchWeb(arguments("query" to "APEK")) }
                assertTrue(says in failure.message.orEmpty(), failure.message)
                assertFailsWith<ToolFailure> { sources.searchHelp(arguments("query" to "sleep timer")) }
            }
        }
}
