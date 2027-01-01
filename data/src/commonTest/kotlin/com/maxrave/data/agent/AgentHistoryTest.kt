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

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject

class AgentHistoryTest {
    private fun json(text: String) = Json.parseToJsonElement(text) as JsonObject

    private val asking = json("""{"role":"assistant","content":null,"tool_calls":[{"id":"a"},{"id":"b"}]}""")

    @Test
    fun wordsComeAsOneTextOrInParts() {
        assertEquals("Hi", json("""{"content":" Hi "}""").words())
        assertEquals("Hi there", json("""{"content":[{"type":"text","text":"Hi "},{"type":"text","text":"there"}]}""").words())
        assertEquals("", asking.words())
    }

    @Test
    fun aMessageWithNoAnswerYetTakesTheNextOneIn() {
        val once = emptyList<JsonObject>().hearing("one")
        assertEquals(listOf(message("user", "one\n\ntwo")), once.hearing("two"))
        assertEquals(3, (once + message("assistant", "yes")).hearing("two").size)
    }

    @Test
    fun everyCallGetsAnAnswer() {
        val open = listOf(message("user", "go"), asking, toolMessage("a", "done"))
        assertEquals(open + toolMessage("b", "stopped"), open.closed("stopped"))
        assertEquals(open.closed("stopped"), open.closed("stopped").closed("stopped"))
        assertEquals(emptyList(), emptyList<JsonObject>().closed("stopped"))
    }

    @Test
    fun whatWasStoppedSaysSoUnlessTheModelWasThrough() {
        val answered = listOf(message("user", "go"), asking, toolMessage("a", "done"), toolMessage("b", "done"))
        assertEquals(answered, answered.stopped("stopped").dropLast(1))
        assertTrue("has stopped this" in answered.stopped("stopped").last().words())
        assertEquals(answered.dropLast(1) + toolMessage("b", "stopped"), answered.dropLast(1).stopped("stopped").dropLast(1))
        val through = answered + message("assistant", "Here")
        assertEquals(through, through.stopped("stopped"))
        assertEquals(emptyList(), emptyList<JsonObject>().stopped("stopped"))
    }

    @Test
    fun aMessageGetsWhatAProviderLeftOutOfItAndNothingElse() {
        assertEquals(asking, asking.answering { 7 })
        val bare = json("""{"content":"Hi","x":1,"tool_calls":[{"id":"","y":2},{"id":"b"}]}""")
        assertEquals(
            json("""{"content":"Hi","x":1,"tool_calls":[{"id":"simpmusic_7","y":2},{"id":"b"}],"role":"assistant"}"""),
            bare.answering { 7 },
        )
        // Two calls of one id could not be told apart by their answers.
        val same = json("""{"role":"assistant","tool_calls":[{"id":"a","y":1},{"id":"a","y":2}]}""")
        assertEquals(
            json("""{"role":"assistant","tool_calls":[{"id":"a","y":1},{"id":"simpmusic_7","y":2}]}"""),
            same.answering { 7 },
        )
    }

    @Test
    fun onlyWhatWasSaidGoesToAnotherProvider() {
        val history =
            listOf(
                message("user", "one"), asking, toolMessage("a", "found"), message("assistant", "two"), message("assistant", "three"),
                message("user", "four"), json("""{"role":"assistant","content":"Let me look","tool_calls":[{"id":"c"}]}"""), toolMessage("c", "found"),
            )
        assertEquals(listOf(message("user", "one"), message("assistant", "two\n\nthree"), message("user", "four")), history.plain())
        assertEquals(listOf(message("user", "four")), history.lastAsked())
    }

    @Test
    fun onlyTheAnswersOfOldRequestsAreCut() {
        val long = "x".repeat(1_000)
        val history = (1..5).flatMap { listOf(message("user", "$it"), asking, toolMessage("a", long), message("assistant", long)) }
        val sent = history.trimmed()
        assertEquals(history.size, sent.size)
        assertEquals(listOf(201, 201, 1_000, 1_000, 1_000), sent.filter { "tool_call_id" in it }.map { it.words().length })
        assertEquals(listOf(1_000), sent.filter { it.words().startsWith("x") && "tool_call_id" !in it }.map { it.words().length }.distinct())
    }

    @Test
    fun whatIsSentBeginsWithARequest() {
        val history = (1..40).flatMap { listOf(message("user", "$it"), message("assistant", "ok")) }
        assertEquals("11", history.trimmed().first().words())
        assertEquals(60, history.trimmed().size)
    }
}

class RunWatchTest {
    private val watch = RunWatch()
    private var now = 0L

    /** A song of 200 s that is left after [heard] ms. */
    private fun song(
        heard: Long,
        length: Long = 200_000,
    ): Boolean {
        watch.onBegin(now)
        // Where the song before was, told once more.
        watch.onPosition(now + 100, 190_000)
        now += heard
        watch.onPosition(now, heard)
        return watch.onLeft(length)
    }

    @Test
    fun aSongLeftEarlyIsSkipped() {
        assertTrue(song(20_000))
        assertTrue(song(500))
        assertFalse(song(150_000))
        // AutoMix begins the next one before this one is over.
        assertFalse(song(50_000, length = 95_000))
        assertTrue(song(5_000, length = 55_000))
        // Some come without their length.
        assertTrue(song(10_000, length = 0))
        assertFalse(song(60_000, length = 0))
    }

    @Test
    fun twoOfTheLastThreeAreTooMany() {
        song(20_000)
        assertFalse(watch.isWrong())
        song(200_000)
        assertFalse(watch.isWrong())
        song(20_000)
        assertTrue(watch.isWrong())
        song(20_000)
        assertFalse(watch.isWrong(), "The count begins again")
    }
}
