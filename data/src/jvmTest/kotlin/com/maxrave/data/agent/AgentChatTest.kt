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

import com.maxrave.data.aitools.aiTool
import com.maxrave.data.mediaservice.QueueStarter
import com.maxrave.domain.data.model.agent.AgentAdding
import com.maxrave.domain.data.model.agent.AgentDeed
import com.maxrave.domain.data.model.agent.AgentFailure
import com.maxrave.domain.data.model.agent.AgentLine
import com.maxrave.domain.data.model.agent.AgentMemory
import com.maxrave.domain.data.model.agent.AgentProblem
import com.maxrave.domain.data.model.agent.AgentRunEvent
import com.maxrave.domain.data.model.agent.AgentState
import com.maxrave.domain.data.model.aitools.AiCaller
import com.maxrave.domain.data.model.aitools.AiPreview
import com.maxrave.domain.data.model.aitools.AiPreviewAnswer
import com.maxrave.domain.data.model.aitools.AiPreviewKind
import com.maxrave.domain.data.model.aitools.AiToolAccess
import com.maxrave.domain.data.model.aitools.AiToolAnswer
import com.maxrave.domain.data.model.aitools.AiToolUse
import com.maxrave.domain.data.model.aitools.AiToolView
import com.maxrave.domain.data.model.aitools.AiToolsSettings
import com.maxrave.domain.data.model.browse.album.Track
import com.maxrave.domain.data.model.searchResult.songs.Artist
import com.maxrave.domain.extension.epochMillisToLocalDateTime
import com.maxrave.domain.manager.AiPreviews
import com.maxrave.domain.mediaservice.handler.MediaPlayerHandler
import com.maxrave.domain.mediaservice.handler.QueueData
import com.maxrave.domain.mediaservice.handler.SimpleMediaState
import com.maxrave.domain.mediaservice.handler.SleepTimerState
import com.maxrave.domain.repository.AgentMemoryRepository
import com.maxrave.domain.repository.AiToolsRepository
import com.maxrave.domain.repository.LocalPlaylistRepository
import com.maxrave.domain.repository.PlaylistRepository
import com.maxrave.domain.repository.SongRepository
import java.lang.reflect.Proxy
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import org.simpmusic.aiservice.WebPage

/** The agent against a model that answers what each test tells it to, and tools that know one queue. */
class AgentChatTest {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    /** What the model was sent, the newest last. */
    private val sent = CopyOnWriteArrayList<List<JsonObject>>()
    private val offered = CopyOnWriteArrayList<List<String>>()
    private val calls = CopyOnWriteArrayList<String>()

    /** The tools whose additions to the queue were to be a part of the music. */
    private val extended = CopyOnWriteArrayList<String>()
    private var model: suspend (step: Int) -> Result<JsonObject> = { says("Done") }
    private var toolAnswers: suspend (name: String) -> AiToolAnswer = { AiToolAnswer("{}") }

    /** What the last call was given, to ask whether it may go on and to say how far it is. */
    private var mayGoOn: () -> Boolean = { false }
    private var isAdded: (done: Int, total: Int) -> Unit = { _, _ -> }

    private val queue = MutableStateFlow<QueueData?>(null)
    private val media = MutableStateFlow<SimpleMediaState>(SimpleMediaState.Initial)
    private val timer = MutableStateFlow(SleepTimerState(false, 0))
    private val switches = MutableStateFlow(AiToolsSettings(isAgentOn = true))
    private val provider = MutableStateFlow("gemini")
    private var time = 1_800_000_000_000L

    private inline fun <reified T : Any> fake(crossinline answer: (name: String, args: List<Any?>) -> Any?): T =
        Proxy.newProxyInstance(T::class.java.classLoader, arrayOf(T::class.java)) { _, method, args -> answer(method.name, args.orEmpty().toList()) } as T

    private val handler =
        fake<MediaPlayerHandler> { name, _ ->
            when (name) {
                "getQueueData" -> queue
                "getSimpleMediaState" -> media
                "getSleepTimerState" -> timer
                "sleepStop" -> {
                    timer.value = SleepTimerState(false, 0)
                    calls.add(name)
                }
                else -> error("Unexpected call: $name")
            }
        }

    private val tools =
        object : AiToolsRepository {
            override val settings = switches
            override val uses = MutableSharedFlow<AiToolUse>()
            override val views = MutableSharedFlow<AiToolView>()
            override val reordered = MutableSharedFlow<Long>()

            override fun tools(caller: AiCaller) =
                flowOf(
                    listOf(
                        "search" to AiToolAccess.LISTEN,
                        "play" to AiToolAccess.PLAY,
                        "edit_queue" to AiToolAccess.QUEUE,
                        "listening_stats" to AiToolAccess.HISTORY,
                    ).filter { (_, access) -> switches.value.of(caller).allows(access) }
                        .map { (name, access) -> aiTool(name, name, name, access, readOnly = false, takes = emptyMap()) },
                )

            override suspend fun update(change: (AiToolsSettings) -> AiToolsSettings) = error("Nobody ticks anything here")

            override suspend fun call(
                name: String,
                arguments: JsonObject,
                caller: String,
                from: AiCaller,
                stillOpen: () -> Boolean,
                granted: Set<AiToolAccess>,
                agreed: Boolean,
                extendsQueue: Boolean,
                onAdded: (done: Int, total: Int) -> Unit,
            ): AiToolAnswer {
                assertEquals(AiCaller.AGENT, from)
                // As the tools themselves do before anything else.
                if (!stillOpen()) return AiToolAnswer("Not any more", isError = true)
                calls += "$name $arguments"
                if (extendsQueue) extended += name
                mayGoOn = stillOpen
                isAdded = onAdded
                val answer = toolAnswers(name)
                if (name == "play" && !answer.isError) begin(caller)
                return answer
            }
        }

    private val waiting = MutableStateFlow<AiPreview?>(null)
    private val answered = CompletableDeferred<AiPreviewAnswer>()
    private val previews =
        object : AiPreviews {
            override val pending = waiting

            override fun answer(
                id: Long,
                answer: AiPreviewAnswer,
            ): Boolean = answered.complete(answer)
        }

    private val kept = MutableStateFlow(emptyList<AgentMemory>())
    private val memory =
        object : AgentMemoryRepository {
            override val memories = kept

            override suspend fun add(
                kind: AgentMemory.Kind,
                text: String,
            ): Long {
                val id = (kept.value.maxOfOrNull { it.id } ?: 0) + 1
                kept.update { listOf(AgentMemory(id, kind, text, time)) + it }
                return id
            }

            override suspend fun remove(id: Long) = kept.update { all -> all.filterNot { it.id == id } }

            override suspend fun clear() = kept.update { emptyList() }
        }

    private val webKey = MutableStateFlow("")
    private val instructions = MutableStateFlow("")

    private val starter =
        QueueStarter(
            handler,
            fake<SongRepository> { name, _ -> error("Unexpected call: $name") },
            fake<PlaylistRepository> { name, _ -> error("Unexpected call: $name") },
            fake<LocalPlaylistRepository> { name, _ -> error("Unexpected call: $name") },
        )

    private val chat =
        AgentChatImpl(
            scope,
            ask = { messages, tools ->
                sent.add(messages)
                offered.add(tools.map { (it.getValue("function").jsonObject.getValue("name") as JsonPrimitive).content })
                model(sent.size)
            },
            provider,
            tools,
            previews,
            memory,
            handler,
            starter,
            AgentSources(docs = { tool, _ -> "$tool answered" }, web = { _, query -> listOf(WebPage("About $query", "https://a.example", null, listOf("Out in 2019"))) }, webKey),
            instructions,
            now = { time },
        )

    @AfterTest
    fun end() = scope.cancel()

    private fun says(text: String) = Result.success(message("assistant", text))

    private fun wants(
        tool: String,
        arguments: String = "{}",
    ) = Result.success(
        buildJsonObject {
            put("role", "assistant")
            put("signature", "kept as it came")
            put(
                "tool_calls",
                buildJsonArray {
                    add(
                        buildJsonObject {
                            put("id", "call")
                            put("function", buildJsonObject { put("name", tool); put("arguments", arguments) })
                        },
                    )
                },
            )
        },
    )

    private fun track(number: Int) =
        Track(
            album = null, artists = listOf(Artist("UC1", "Someone")), duration = "3:20", durationSeconds = 200, isAvailable = true, isExplicit = false,
            likeStatus = null, thumbnails = null, title = "Song $number", videoId = "aaaaaaaaa%02d".format(number), videoType = null, category = null,
            feedbackTokens = null, resultType = null, rowId = number.toLong(),
        )

    private fun begin(name: String) {
        queue.value = QueueData(data = QueueData.Data((1..12).map(::track), playlistName = name, playingRowId = 1))
    }

    /** The next song begins after [heard] ms of the one that plays. */
    private suspend fun next(heard: Long) {
        // What watches the run runs beside this: each thing is given time to be seen before the next.
        delay(50)
        media.value = SimpleMediaState.Progress(0)
        delay(50)
        time += heard
        media.value = SimpleMediaState.Progress(heard)
        delay(50)
        queue.update { it?.copy(data = it.data.copy(playingRowId = it.data.playingRowId!! + 1)) }
        delay(50)
    }

    private fun test(work: suspend () -> Unit) = runBlocking { withTimeout(20.seconds) { work() } }

    private suspend fun until(met: (AgentState) -> Boolean): AgentState = chat.state.first(met)

    private suspend fun ask(text: String): AgentState {
        chat.seen()
        chat.send(text)
        return until { it.lines.any { line -> line is AgentLine.Asked && line.text == text } && it.isUnseen && !it.isWorking }.also { chat.seen() }
    }

    private suspend fun requests(count: Int) {
        while (sent.size < count) delay(5)
    }

    private fun lastSent() = sent.last().last().words()

    private val session = """{"action":"begin","title":"Soft","ids":[${(1..12).joinToString { "\"song:${track(it).videoId}\"" }}]}"""

    /** The same with an end, eight minutes from now. */
    private fun shortSession(): String {
        val end = epochMillisToLocalDateTime(time + 8 * 60_000)
        return session.replaceFirst("{", "{\"until\":\"%02d:%02d\",".format(end.hour, end.minute))
    }

    private suspend fun beginSession() {
        model = { step -> if (step == 1) wants("listening_session", session) else says("Here you go") }
        ask("Something soft while I work")
        model = { says("ok") }
    }

    @Test
    fun `the model gets the answers of its tools and its own message as it came`() =
        test {
            toolAnswers = { AiToolAnswer("""{"items":[]}""") }
            model = { step -> if (step == 1) wants("search", """{"query":"rain"}""") else says("Nothing found") }
            val state = ask("Rain sounds")
            assertEquals(listOf("""search {"query":"rain"}"""), calls)
            assertEquals("Nothing found", (state.lines.last() as AgentLine.Said).text)
            assertEquals(AgentDeed.SEARCH, state.lines.filterIsInstance<AgentLine.Did>().single().deed)
            val (system, user, asked, answer) = sent.last()
            assertEquals("system", (system["role"] as JsonPrimitive).content)
            assertTrue(user.words().endsWith("Rain sounds"))
            assertEquals("kept as it came", (asked["signature"] as JsonPrimitive).content)
            assertEquals("""{"items":[]}""", answer.words())
        }

    @Test
    fun `what the user wants in every chat stands behind the rules and before what is remembered`() =
        test {
            kept.value = listOf(AgentMemory(1, AgentMemory.Kind.LIKES, "Likes rain", time))
            ask("Hello")
            assertFalse("<instructions>" in sent.last().first().words())
            instructions.value = "Answer in one line"
            ask("Again")
            val system = sent.last().first().words()
            val places = listOf("You are the agent", "<instructions>\nAnswer in one line\n</instructions>", "Likes rain").map(system::indexOf)
            assertTrue(-1 !in places && places == places.sorted(), system)
        }

    @Test
    fun `the agent has its own tools beside the ticked ones`() =
        test {
            ask("Hello")
            assertEquals(listOf("search", "play", "edit_queue", "listening_session", "remember", "forget", "search_help", "read_help", "web_search"), offered.last())
            switches.update { it.copy(ticked = emptySet()) }
            ask("Again")
            assertEquals(listOf("search", "remember", "forget", "search_help", "read_help", "web_search"), offered.last())
        }

    @Test
    fun `what the web says reaches the model, and so does what it takes to ask it`() =
        test {
            model = { step -> if (step == 1) wants("web_search", """{"query":"Exposed by APEK"}""") else says("It takes a key") }
            assertEquals(AgentDeed.WEB_NO_KEY, ask("Who is that?").lines.filterIsInstance<AgentLine.Did>().single().deed)
            assertTrue("Exa API key" in lastSent())
            sent.clear()
            webKey.value = "exa"
            model = { step -> if (step == 1) wants("web_search", """{"query":"Exposed by APEK"}""") else says("Out in 2019") }
            val state = ask("When did it come out?")
            assertEquals("""[{"title":"About Exposed by APEK","url":"https://a.example","text":"Out in 2019"}]""", lastSent())
            assertEquals(AgentDeed.WEB, state.lines.filterIsInstance<AgentLine.Did>().last().deed)
        }

    @Test
    fun `an answer beside what a tool does not know is held back until the web was thought of`() =
        test {
            toolAnswers = { AiToolAnswer("""{"name":"APEK","not_known_here":"what styles they make"}""") }
            model = { step -> if (step == 1 || step == 3) wants("open_item", """{"id":"artist:UC1"}""") else says(if (step == 2) "House, going by one song" else "Progressive house") }
            val said = ask("What does APEK make?").lines.filterIsInstance<AgentLine.Said>()
            assertEquals(listOf("Progressive house"), said.map { it.text })
            assertTrue("what styles they make" in sent[2].last().words())
            // Once for each request, whatever it looks up after that.
            assertEquals(4, sent.size)
        }

    @Test
    fun `an answer that was held back is given when nothing comes after it`() =
        test {
            toolAnswers = { AiToolAnswer("""{"name":"APEK","not_known_here":"what styles they make"}""") }
            for (last in listOf(Result.failure(AgentFailure(AgentProblem.LIMIT)), says(""))) {
                sent.clear()
                model = { step ->
                    when (step) {
                        1 -> wants("open_item", """{"id":"artist:UC1"}""")
                        2 -> says("House, going by one song")
                        else -> last
                    }
                }
                val state = ask("What does APEK make?")
                assertEquals("House, going by one song", (state.lines.last() as AgentLine.Said).text)
                assertNull(state.problem)
            }
        }

    @Test
    fun `the model is told which song plays with what the user asks`() =
        test {
            begin("Mix")
            ask("What is this?")
            assertTrue(sent.last().last().words().contains("""; playing "Song 1" by Someone, song:aaaaaaaaa01) What is this?"""))
        }

    @Test
    fun `before its last step the model is told to answer`() =
        test {
            toolAnswers = { AiToolAnswer("{}") }
            model = { step -> if (step < 12) wants("search", """{"query":"$step"}""") else says("This is what I found") }
            val state = ask("Look everywhere")
            assertEquals("This is what I found", (state.lines.last() as AgentLine.Said).text)
            assertTrue(lastSent().endsWith("Answer the user with what you have found."))
            assertEquals(null, state.problem)
        }

    @Test
    fun `what went wrong is told and can be tried again without saying it twice`() =
        test {
            model = { Result.failure(AgentFailure(AgentProblem.LIMIT, "Slow down")) }
            val state = ask("Rain sounds")
            assertEquals(AgentProblem.LIMIT to "Slow down", state.problem to state.said)
            model = { says("Here") }
            chat.retry()
            assertNull(until { it.lines.lastOrNull() is AgentLine.Said && !it.isWorking }.problem)
            assertEquals(1, sent.last().count { it.words().endsWith("Rain sounds") })
        }

    @Test
    fun `the same thing asked for again and again comes to an end`() =
        test {
            model = { wants("search") }
            assertEquals(AgentProblem.FAILED, ask("Rain sounds").problem)
            assertEquals(12, sent.size)
        }

    @Test
    fun `a long change goes on after the answer but not after stop`() =
        test {
            model = { step -> if (step == 1) wants("edit_playlist") else says("The rest is on its way") }
            toolAnswers = {
                isAdded(12, 20)
                assertEquals(AgentAdding(12, 20), chat.state.value.adding)
                AiToolAnswer("{}")
            }
            assertNull(ask("Add these").adding)
            assertTrue(mayGoOn())
            // The agent does nothing any more, whatever is still added.
            isAdded(13, 20)
            assertNull(chat.state.value.adding)
            toolAnswers = { awaitCancellation() }
            model = { wants("edit_playlist") }
            chat.send("And these")
            until { it.doing == AgentDeed.PLAYLIST }
            while (calls.size < 2) delay(5)
            chat.stop()
            until { !it.isWorking }
            assertFalse(mayGoOn())
        }

    @Test
    fun `stop leaves no call without an answer`() =
        test {
            toolAnswers = { awaitCancellation() }
            model = { wants("search") }
            chat.send("Rain sounds")
            until { it.doing == AgentDeed.SEARCH }
            chat.stop()
            assertNull(until { !it.isWorking && it.lines.isNotEmpty() }.problem)
            model = { says("Hi") }
            ask("Never mind")
            val answers = sent.last().filter { "tool_call_id" in it }
            assertEquals(1, answers.size)
            assertTrue("stopped" in answers.single().words())
        }

    @Test
    fun `a request that was stopped before it had an answer is not taken up with the next`() =
        test {
            model = { awaitCancellation() }
            chat.send("Play this album")
            requests(1)
            chat.stop()
            until { !it.isWorking }
            model = { says("A song") }
            ask("What is playing?")
            val said = lastSent()
            assertTrue(said.indexOf("Leave it") in said.indexOf("Play this album")..said.indexOf("What is playing?"), said)
        }

    @Test
    fun `what was listened to is sent to nobody once it may not be read`() =
        test {
            switches.update { it.copy(ticked = it.ticked + AiToolAccess.HISTORY) }
            toolAnswers = { AiToolAnswer("Adele 40 times") }
            model = { step -> if (step == 1) wants("listening_stats") else says("You play Adele a lot") }
            ask("What do I listen to?")
            model = { says("ok") }
            ask("And now?")
            assertTrue(sent.last().any { "Adele" in it.words() })
            switches.update { it.copy(ticked = it.ticked - AiToolAccess.HISTORY) }
            ask("Something else")
            assertTrue(sent.last().none { "Adele" in it.words() })
            assertTrue(lastSent().endsWith("Something else"))
        }

    @Test
    fun `an answer is dropped when the user takes away meanwhile what it was made of`() =
        test {
            switches.update { it.copy(ticked = it.ticked + AiToolAccess.HISTORY) }
            toolAnswers = { AiToolAnswer("Adele 40 times") }
            model = { step ->
                when (step) {
                    1 -> wants("listening_stats")
                    2 -> wants("search", """{"query":"Adele"}""").also { switches.update { it.copy(ticked = it.ticked - AiToolAccess.HISTORY) } }
                    else -> says("ok")
                }
            }
            assertNull(ask("More of what I like").problem)
            assertTrue(calls.none { it.startsWith("search") }, calls.toString())
            assertEquals(2, sent.size)
            ask("Rain sounds")
            assertTrue(sent.last().none { "Adele" in it.words() })
        }

    @Test
    fun `nothing more is asked when that happens while a tool works`() =
        test {
            switches.update { it.copy(ticked = it.ticked + AiToolAccess.HISTORY) }
            toolAnswers = { AiToolAnswer("{}").also { switches.update { it.copy(ticked = it.ticked - AiToolAccess.HISTORY) } } }
            model = { wants("search") }
            assertNull(ask("More of what I like").problem)
            assertEquals(1, sent.size)
            // Nor of another provider, which would not know what is done already.
            toolAnswers = { AiToolAnswer("{}").also { provider.value = "groq" } }
            assertNull(ask("Add some of it").problem)
            assertEquals(2, sent.size)
        }

    @Test
    fun `another provider gets what was said, without the calls of the one before`() =
        test {
            model = { step -> if (step == 1) wants("search") else says("Found it") }
            ask("Rain sounds")
            provider.value = "groq"
            model = { says("ok") }
            ask("Louder")
            assertEquals(listOf("system", "user", "assistant", "user"), sent.last().map { (it.getValue("role") as JsonPrimitive).content })
            assertTrue(sent.last().none { "signature" in it || "tool_calls" in it })
        }

    @Test
    fun `switched off, it stops right where it is`() =
        test {
            toolAnswers = { awaitCancellation() }
            model = { wants("search") }
            chat.send("Rain sounds")
            until { it.doing == AgentDeed.SEARCH }
            switches.update { it.copy(isAgentOn = false) }
            until { !it.isWorking }
            assertEquals(1, sent.size)
        }

    @Test
    fun `a new chat begins with nothing but what is remembered`() =
        test {
            model = { step -> if (step == 1) wants("remember", """{"kind":"likes","text":"Likes piano at work"}""") else says("Noted") }
            val line = ask("I like piano at work").lines.filterIsInstance<AgentLine.Remembered>().single()
            assertEquals(AgentMemory.Kind.LIKES, line.memory.kind)
            chat.newChat()
            assertEquals(AgentState(), chat.state.value)
            ask("Hello")
            assertEquals(2, sent.last().size)
            assertTrue("Likes piano at work" in sent.last().first().words())
        }

    @Test
    fun `what was noted from the listening history goes to nobody who may not read that`() =
        test {
            switches.update { it.copy(ticked = it.ticked + AiToolAccess.HISTORY) }
            toolAnswers = { AiToolAnswer("Adele 40 times", tellsHistory = true) }
            model = { step ->
                when (step) {
                    1 -> wants("listening_stats")
                    2 -> wants("remember", """{"kind":"likes","text":"Plays Adele most"}""")
                    else -> says("Noted")
                }
            }
            ask("Remember whom I play most")
            chat.newChat()
            model = { step -> if (step == 4) wants("remember", """{"kind":"asked","text":"Adele first, always"}""") else says("Noted") }
            ask("Hello")
            assertTrue("Plays Adele most" in sent.last().first().words())
            assertEquals(listOf(AgentMemory.Kind.HEARD, AgentMemory.Kind.HEARD), kept.value.map { it.kind })
            switches.update { it.copy(ticked = it.ticked - AiToolAccess.HISTORY) }
            ask("Again")
            assertTrue("Adele" !in sent.last().first().words())
        }

    @Test
    fun `what the model notes down before it has seen the history is no part of it`() =
        test {
            switches.update { it.copy(ticked = it.ticked + AiToolAccess.HISTORY) }
            toolAnswers = { AiToolAnswer("Adele 40 times", tellsHistory = true) }
            val both = listOf(wants("listening_stats"), wants("remember", """{"kind":"asked","text":"Never play live versions"}"""))
            model = { step ->
                if (step == 1) {
                    Result.success(JsonObject(both[0].getOrThrow() + ("tool_calls" to JsonArray(both.flatMap { it.getOrThrow().toolCalls() }))))
                } else {
                    says("Noted")
                }
            }
            ask("No live versions, ever. And what did I play this week?")
            assertEquals(AgentMemory.Kind.ASKED, kept.value.single().kind)
        }

    @Test
    fun `undo takes back what was remembered, and the model hears of it`() =
        test {
            model = { step -> if (step == 1) wants("remember", """{"kind":"asked","text":"Never play live versions"}""") else says("Noted") }
            chat.forget(ask("No live versions, ever").lines.filterIsInstance<AgentLine.Remembered>().single().id)
            assertTrue(chat.state.value.lines.filterIsInstance<AgentLine.Remembered>().single().isUndone)
            kept.first { it.isEmpty() }
            ask("Play something")
            assertTrue("took back" in lastSent())
        }

    @Test
    fun `what is said while a change is shown is about that change`() =
        test {
            val done = CompletableDeferred<Unit>()
            toolAnswers = { done.await().let { AiToolAnswer("{}") } }
            model = { step -> if (step == 1) wants("search") else says("Ok") }
            chat.send("Make a playlist")
            until { it.doing == AgentDeed.SEARCH }
            waiting.value = AiPreview(9, AiCaller.AGENT, "SimpMusic", AiPreviewKind.CREATE, "Rain")
            chat.send("Call it Storm")
            assertEquals(AiPreviewAnswer(accepted = false, said = "Call it Storm"), answered.await())
            waiting.value = null
            done.complete(Unit)
            assertEquals(1, until { !it.isWorking && it.lines.lastOrNull() is AgentLine.Said }.lines.count { it is AgentLine.Asked && it.text == "Call it Storm" })
            assertEquals(2, sent.size)
        }

    @Test
    fun `a session begins with its songs and shows them`() =
        test {
            beginSession()
            val state = chat.state.value
            val run = assertNotNull(state.run)
            assertEquals("Soft", run.title)
            assertNull(run.until)
            assertEquals(listOf(AgentRunEvent.Kind.QUEUED to 12), run.events.map { it.kind to it.count })
            assertEquals(12, state.lines.filterIsInstance<AgentLine.Songs>().single().songs.size)
            assertEquals(run, state.lines.filterIsInstance<AgentLine.Run>().single().run)
        }

    @Test
    fun `two skipped songs wake the model, in silence`() =
        test {
            beginSession()
            val before = chat.state.value.lines.size
            time += 600_000
            next(heard = 200_000)
            assertEquals(2, sent.size)
            next(heard = 10_000)
            next(heard = 10_000)
            requests(3)
            assertTrue("\"Song 2\" by Someone and \"Song 3\" by Someone" in lastSent(), lastSent())
            delay(100)
            val state = chat.state.value
            assertEquals(before, state.lines.size)
            assertFalse(state.isUnseen)
            assertEquals(listOf("Song 1"), state.run?.played?.map { it.title })
            assertEquals(AgentRunEvent.Kind.SKIPPED, state.run?.events?.last()?.kind)
        }

    @Test
    fun `a song that was heard in between hides none of the two that were skipped`() =
        test {
            beginSession()
            next(heard = 10_000)
            next(heard = 200_000)
            next(heard = 10_000)
            requests(3)
            assertTrue("Song 1" in lastSent() && "Song 3" in lastSent())
        }

    @Test
    fun `few songs left wake the model`() =
        test {
            beginSession()
            time += 600_000
            repeat(7) { next(heard = 200_000) }
            assertEquals(2, sent.size)
            next(heard = 200_000)
            requests(3)
            assertTrue("Only 3 songs" in lastSent(), lastSent())
            // Nobody has asked for it, so it cannot play anything.
            assertEquals(listOf("search", "edit_queue", "listening_session", "remember", "search_help", "read_help", "web_search"), offered.last())
        }

    @Test
    fun `a wake that has changed the queue is not made up for when it fails after that`() =
        test {
            beginSession()
            next(heard = 10_000)
            model = { if (sent.size == 3) wants("edit_queue", """{"action":"add","ids":["song:aaaaaaaaaaa"]}""") else Result.failure(AgentFailure(AgentProblem.NO_CONNECTION)) }
            next(heard = 10_000)
            requests(4)
            until { !it.isWorking }
            time += 600_000
            next(heard = 200_000)
            delay(200)
            assertEquals(4, sent.size)
        }

    @Test
    fun `without the tick for the queue the model is not asked for songs`() =
        test {
            beginSession()
            time += 600_000
            switches.update { it.copy(ticked = it.ticked - AiToolAccess.QUEUE) }
            queue.update { it?.copy(data = it.data.copy(listTracks = it.data.listTracks.take(3))) }
            delay(200)
            assertEquals(2, sent.size)
        }

    @Test
    fun `a request that failed neither stops a session nor is taken up by it`() =
        test {
            beginSession()
            model = { Result.failure(AgentFailure(AgentProblem.NO_CONNECTION)) }
            assertEquals(AgentProblem.NO_CONNECTION, ask("Rain sounds").problem)
            model = { says("ok") }
            time += 600_000
            sent.clear()
            queue.update { it?.copy(data = it.data.copy(listTracks = it.data.listTracks.take(3))) }
            requests(1)
            assertTrue("Only 2 songs" in lastSent() && "has stopped this" in lastSent(), lastSent())
            delay(100)
            assertEquals(AgentProblem.NO_CONNECTION, chat.state.value.problem)
            chat.retry()
            requests(2)
            assertTrue(lastSent().endsWith("Rain sounds"), lastSent())
        }

    @Test
    fun `a session that ends soon gets songs only when it would run out before that`() =
        test {
            timer.value = SleepTimerState(false, 8)
            model = { step -> if (step == 1) wants("listening_session", shortSession()) else says("Here you go") }
            ask("Something soft for eight minutes")
            model = { says("ok") }
            // Ten minutes of music, and then less than seven.
            queue.update { it?.copy(data = it.data.copy(listTracks = it.data.listTracks.take(3))) }
            delay(200)
            assertEquals(2, sent.size)
            queue.update { it?.copy(data = it.data.copy(listTracks = it.data.listTracks.take(2))) }
            requests(3)
            assertTrue("Only 1 song" in lastSent(), lastSent())
        }

    @Test
    fun `what a wake adds belongs to the music, and what the user asks for does not`() =
        test {
            val add = """{"action":"add","ids":["song:aaaaaaaaaaa"]}"""
            beginSession()
            var isAdded = false
            model = { if (isAdded) says("Added") else wants("edit_queue", add).also { isAdded = true } }
            ask("Add this one")
            assertEquals(emptyList(), extended.toList())
            time += 3 * 60_000
            model = { if (extended.isEmpty()) wants("edit_queue", add) else says("ok") }
            queue.update { it?.copy(data = it.data.copy(listTracks = it.data.listTracks.take(3))) }
            while (extended.isEmpty()) delay(20)
            assertEquals(listOf("edit_queue"), extended.toList())
        }

    @Test
    fun `songs the user takes out of the queue wake the model as well`() =
        test {
            beginSession()
            delay(50)
            time += 3 * 60_000
            queue.update { it?.copy(data = it.data.copy(listTracks = it.data.listTracks.take(3))) }
            requests(3)
            assertTrue("Only 2 songs" in lastSent(), lastSent())
        }

    @Test
    fun `other music ends a session, and the model hears of it with the next message`() =
        test {
            beginSession()
            delay(50)
            begin("An album")
            val run = until { it.run == null }.lines.filterIsInstance<AgentLine.Run>().single().run
            assertNotNull(run.endedAt)
            assertEquals(2, sent.size)
            ask("What is this?")
            assertTrue("something else" in lastSent())
        }

    @Test
    fun `the song a session ends in counts when most of it was heard`() =
        test {
            beginSession()
            delay(50)
            media.value = SimpleMediaState.Progress(0)
            delay(50)
            time += 150_000
            media.value = SimpleMediaState.Progress(150_000)
            delay(50)
            begin("An album")
            val run = until { it.run == null }.lines.filterIsInstance<AgentLine.Run>().single().run
            assertEquals(listOf("Song 1"), run.played.map { it.title })
        }

    @Test
    fun `music the user puts on while a session begins is not taken for the session's`() =
        test {
            model = { step -> if (step == 1) wants("listening_session", session) else says("Here you go") }
            chat.send("Something soft while I work")
            queue.first { it?.data?.playlistName == "Soft" }
            begin("An album")
            val run = until { it.run == null && it.lines.any { line -> line is AgentLine.Run } }.lines.filterIsInstance<AgentLine.Run>().single().run
            assertNotNull(run.endedAt)
        }

    @Test
    fun `what the user has put on while the songs were looked for stays on`() =
        test {
            begin("Mix")
            toolAnswers = { name ->
                if (name == "search") begin("An album")
                // As the tools themselves do right before they change anything.
                if (name == "play" && !mayGoOn()) AiToolAnswer("Not any more", isError = true) else AiToolAnswer("{}")
            }
            model = { step -> if (step == 1) wants("search") else if (step == 2) wants("listening_session", session) else says("Then not") }
            assertNull(ask("Something soft while I work").run)
            assertEquals("An album", queue.value?.data?.playlistName)
        }

    @Test
    fun `what the user has only just put on is not ended for the agent's own music`() =
        test {
            for ((tool, arguments) in listOf("play" to "{}", "edit_queue" to """{"action":"play","row":"1"}""", "playback_control" to """{"action":"next"}""", "listening_session" to session)) {
                model = { step -> if (step % 3 == 1) wants("search") else if (step % 3 == 2) wants(tool, arguments) else says("Then not") }
                // It still loads, so the queue is the one from before.
                toolAnswers = { name -> AiToolAnswer("{}").also { if (name == "search") starter.start { awaitCancellation() } } }
                assertNull(ask("Something soft, by $tool").run)
                assertTrue("has put on something else" in lastSent(), lastSent())
            }
            assertTrue(calls.none { it.startsWith("play") || it.startsWith("edit_queue ") }, calls.toString())
        }

    @Test
    fun `once the user was faster nothing else is put on in that request`() =
        test {
            toolAnswers = { name ->
                // The tool saw it before it had started anything itself.
                if (name == "play") starter.start { awaitCancellation() }
                AiToolAnswer("Not allowed", isError = true)
            }
            model = { step -> if (step <= 2) wants("play", """{"try":$step}""") else says("Then not") }
            ask("Something soft")
            assertEquals(1, calls.count { it.startsWith("play ") })
        }

    @Test
    fun `a session gets no end once the user has put on something else`() =
        test {
            beginSession()
            val later = """{"action":"update",${shortSession().substringAfter("{").substringBefore(",")}}"""
            model = { step -> if (step == 3) wants("search") else if (step == 4) wants("listening_session", later) else says("Then not") }
            toolAnswers = { name -> AiToolAnswer("{}").also { if (name == "search") starter.start { awaitCancellation() } } }
            ask("Eight more minutes")
            assertTrue("has put on something else" in lastSent(), lastSent())
            assertTrue(calls.none { it.startsWith("playback_control") }, calls.toString())
        }

    @Test
    fun `a play that failed does not keep the agent from the next one`() =
        test {
            toolAnswers = { name ->
                var number = 0
                starter.start(numbered = { number = it }) { }
                AiToolAnswer("{}", startedAs = number, isError = calls.count { it.startsWith("play ") } == 1)
            }
            model = { step -> if (step <= 2) wants("play", """{"try":$step}""") else says("Here you go") }
            ask("Something soft")
            assertEquals(2, calls.count { it.startsWith("play ") })
        }

    @Test
    fun `a session without an end takes off only the timer the session before has set`() =
        test {
            var timers = 0
            toolAnswers = { name ->
                if (name == "playback_control") timer.value = SleepTimerState(false, 8, id = ++timers)
                AiToolAnswer("{}")
            }
            var arguments = shortSession()
            model = { step -> if (step % 2 == 1) wants("listening_session", arguments) else says("Here you go") }

            fun offs() = calls.count { it == "sleepStop" }
            ask("Eight minutes")
            arguments = session
            ask("All evening")
            assertEquals(1, offs())
            arguments = shortSession()
            ask("Eight minutes again")
            // As many minutes as before, but by the user.
            timer.value = SleepTimerState(false, 8, id = ++timers)
            arguments = session
            ask("All night")
            assertEquals(1, offs(), calls.toString())
        }

    @Test
    fun `a session without an end leaves the timer of the user as it is`() =
        test {
            timer.value = SleepTimerState(false, 30)
            model = { step -> if (step % 2 == 1) wants("listening_session", session) else says("Here you go") }
            ask("Something soft")
            until { it.run?.until != null }
            ask("Something else soft")
            assertTrue(calls.none { it.startsWith("playback_control") }, calls.toString())
        }

    @Test
    fun `the sleep timer ends a session, with a word about it`() =
        test {
            beginSession()
            delay(50)
            timer.value = SleepTimerState(false, 30)
            assertEquals(time + 30 * 60_000, until { it.run?.until != null }.run?.until)
            model = { says("That was it") }
            timer.value = SleepTimerState(true, 0)
            val state = until { it.isUnseen }
            assertNull(state.run)
            assertEquals("That was it", (state.lines.last() as AgentLine.Said).text)
        }

    @Test
    fun `two presses save one playlist, and one that failed can be pressed again`() =
        test {
            beginSession()
            val songs = chat.state.value.lines.filterIsInstance<AgentLine.Songs>().single()
            toolAnswers = { AiToolAnswer("""{"id":"my_playlist:1"}""") }
            repeat(2) { chat.save(songs.id) }
            until { state -> state.lines.any { it is AgentLine.Songs && it.isSaved } }
            delay(100)
            assertEquals(1, calls.count { it.startsWith("edit_playlist") })
            val run = chat.state.value.lines.filterIsInstance<AgentLine.Run>().single()
            next(heard = 200_000)
            until { it.run?.played?.size == 1 }
            toolAnswers = { AiToolAnswer("No", isError = true) }
            chat.save(run.id)
            until { state -> state.lines.none { it is AgentLine.Run && it.isSaved } && calls.count { it.startsWith("edit_playlist") } == 2 }
        }

    @Test
    fun `a session of too few songs is refused in words`() =
        test {
            model = { step -> if (step == 1) wants("listening_session", """{"action":"begin","title":"Soft","ids":["song:aaaaaaaaaaa"]}""") else says("Sorry") }
            assertNull(ask("Something soft").run)
            assertTrue(lastSent().startsWith("Error:"))
            assertEquals(emptyList(), calls)
        }
}
