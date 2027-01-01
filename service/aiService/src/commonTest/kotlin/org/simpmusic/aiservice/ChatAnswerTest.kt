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
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class ChatAnswerTest {
    private fun failure(status: Int, body: String) = assertFailsWith<AgentFailure> { parseChatAnswer(status, body) }

    @Test
    fun theMessageKeepsWhatTheProviderPutIntoIt() {
        val message =
            """{"role":"assistant","content":null,"tool_calls":[{"id":"1","type":"function",""" +
                """"extra_content":{"google":{"thought_signature":"abc"}},"function":{"name":"play","arguments":"{}"}}],"reasoning_details":[{"x":1}]}"""
        assertEquals(message, parseChatAnswer(200, """{"choices":[{"index":0,"message":$message}],"usage":{}}""").toString())
    }

    @Test
    fun whatWentWrongIsSortedByWhatTheUserCanDo() {
        // Gemini's error comes in a list.
        val gemini = failure(400, """[{"error":{"code":400,"message":"API key not valid."}}]""")
        assertEquals(AgentProblem.REJECTED to "API key not valid.", gemini.problem to gemini.message)
        assertEquals(AgentProblem.LIMIT, failure(429, "").problem)
        assertEquals(AgentProblem.LIMIT, failure(402, """{"error":"No credits"}""").problem)
        assertEquals("No credits", failure(402, """{"error":"No credits"}""").message)
        assertEquals(AgentProblem.FAILED, failure(503, "<html>").problem)
        // A router's own answer about the provider behind it.
        assertEquals(AgentProblem.LIMIT, failure(200, """{"error":{"code":429,"message":"Slow down"}}""").problem)
        assertEquals(AgentProblem.FAILED, failure(200, """{"choices":[]}""").problem)
        // It broke off in the middle of the answer.
        val broken = """{"choices":[{"message":{"content":"Soft pi"},"error":{"code":429,"message":"Slow down"}}]}"""
        assertEquals(AgentProblem.LIMIT, failure(200, broken).problem)
        assertEquals(1, parseChatAnswer(200, """{"error":null,"choices":[{"error":null,"message":{"content":"Hi"}}]}""").size)
        assertEquals(200, failure(500, """{"error":{"message":"${"x".repeat(900)}"}}""").message?.length)
    }
}
