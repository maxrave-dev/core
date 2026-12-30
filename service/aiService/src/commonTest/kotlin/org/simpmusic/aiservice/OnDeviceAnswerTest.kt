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

import com.maxrave.domain.data.model.agent.AgentFailure
import com.maxrave.domain.data.model.agent.AgentProblem
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class OnDeviceAnswerTest {
    private fun failure(answer: String) = assertFailsWith<AgentFailure> { parseOnDeviceAnswer(answer) }

    @Test
    fun aRequestIsOneLineAndNamesOnlyWhatThereIs() {
        val message =
            buildJsonObject {
                put("role", "user")
                put("content", "one\ntwo")
            }
        val tool = buildJsonObject { put("type", "function") }
        assertEquals("""{"messages":[{"role":"user","content":"one\ntwo"}]}""", onDeviceRequest(listOf(message), emptyList(), isJson = false))
        assertEquals(
            """{"messages":[],"tools":[{"type":"function"}],"response_format":{"type":"json_object"}}""",
            onDeviceRequest(emptyList(), listOf(tool), isJson = true),
        )
    }

    @Test
    fun theMessageComesAsItIs() {
        val message =
            """{"role":"assistant","content":null,"tool_calls":[{"id":"call_1","type":"function","function":{"name":"play","arguments":"{}"}}]}"""
        assertEquals(message, parseOnDeviceAnswer("""{"message":$message}""").toString())
    }

    @Test
    fun whatTheUserCanDoSomethingAboutIsToldInItsWords() {
        val off = failure("""{"error":{"kind":"unavailable","message":"Turn on Apple Intelligence in the system settings."}}""")
        assertEquals(AgentProblem.REJECTED to "Turn on Apple Intelligence in the system settings.", off.problem to off.message)
        for (kind in listOf("too_long", "refused")) {
            assertEquals(AgentProblem.REJECTED, failure("""{"error":{"kind":"$kind","message":"Why"}}""").problem)
        }
        for (answer in listOf("""{"error":{"kind":"failed","message":"Error 1019"}}""", """{"error":{"kind":"busy","message":"Later"}}""", """{"error":{}}""", """{"message":null}""", "[]", "")) {
            assertEquals(AgentProblem.FAILED, failure(answer).problem)
        }
    }

    @Test
    fun longLyricsGoInPiecesAndNoLineIsCut() {
        val lines = (0..4).associate { it.toString() to "x".repeat(40) }
        assertEquals(listOf(listOf("0", "1"), listOf("2", "3"), listOf("4")), lines.inParts(100).map { it.keys.toList() })
        assertEquals(lines, lines.inParts(100).fold(emptyMap<String, String>()) { all, part -> all + part })
        assertEquals(1, mapOf("0" to "x".repeat(500)).inParts(100).size)
        assertEquals(emptyList(), emptyMap<String, String>().inParts(100))
    }
}
