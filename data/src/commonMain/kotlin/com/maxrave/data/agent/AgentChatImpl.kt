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

import com.maxrave.data.aitools.NOT_ALLOWED
import com.maxrave.data.aitools.NOT_KNOWN
import com.maxrave.data.aitools.ToolArguments
import com.maxrave.data.aitools.ToolFailure
import com.maxrave.data.aitools.fail
import com.maxrave.data.aitools.required
import com.maxrave.data.aitools.texts
import com.maxrave.data.mediaservice.ListStart
import com.maxrave.data.mediaservice.QueueStarter
import com.maxrave.domain.data.model.agent.AgentAdding
import com.maxrave.domain.data.model.agent.AgentDeed
import com.maxrave.domain.data.model.agent.AgentFailure
import com.maxrave.domain.data.model.agent.AgentLine
import com.maxrave.domain.data.model.agent.AgentMemory
import com.maxrave.domain.data.model.agent.AgentProblem
import com.maxrave.domain.data.model.agent.AgentRun
import com.maxrave.domain.data.model.agent.AgentRunEvent
import com.maxrave.domain.data.model.agent.AgentState
import com.maxrave.domain.data.model.aitools.AiCaller
import com.maxrave.domain.data.model.aitools.AiPreviewAnswer
import com.maxrave.domain.data.model.aitools.AiTool
import com.maxrave.domain.data.model.aitools.AiToolAccess
import com.maxrave.domain.data.model.aitools.AiToolAnswer
import com.maxrave.domain.data.model.browse.album.Track
import com.maxrave.domain.data.model.mediaService.QueueSource
import com.maxrave.domain.extension.epochMillisToLocalDateTime
import com.maxrave.domain.manager.AgentChat
import com.maxrave.domain.manager.AiPreviews
import com.maxrave.domain.mediaservice.handler.MediaPlayerHandler
import com.maxrave.domain.mediaservice.handler.QueueData
import com.maxrave.domain.mediaservice.handler.SimpleMediaState
import com.maxrave.domain.repository.AgentMemoryRepository
import com.maxrave.domain.repository.AiToolsRepository
import com.maxrave.domain.utils.Telemetry
import com.maxrave.logger.Logger
import kotlin.concurrent.Volatile
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.time.Clock
import kotlin.time.Duration.Companion.minutes
import kotlin.time.ExperimentalTime
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.filterIsInstance
import kotlinx.coroutines.flow.filterNot
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.flow.updateAndGet
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put

private const val TAG = "Agent"

/** What the tools call the agent. */
private const val LABEL = "SimpMusic"

/** How often the model is asked for one request of the user. */
private const val MAX_STEPS = 12
private const val LONGEST_ANSWER = 16_000
private const val MOST_MEMORIES = 50
private const val SONGS_SHOWN = 50
private const val COVERS = 4
private const val SESSION_AT_LEAST = 5

/** How often the queue is looked at while it fills, and how long apart. */
private const val FILLS_WITHIN = 20
private const val FILLS_STEP_MS = 250L

/** The model is asked for more songs when no more than this many are left. */
private const val FEW_SONGS = 3

private val WAKE_REST = 2.minutes
private const val MOST_WAKES = 20

/** How soon it is tried again to ask for songs when the model was busy, or had only just been asked. */
private const val ASKS_AGAIN_MS = 15_000L
private const val LONGEST_RUN_MINUTES = 600

/** What tells of the user or their home: the outputs have the names of what stands there, and the sound is kept by output. */
private val READS = AiToolAccess.DATA.toSet() + AiToolAccess.OUTPUTS + AiToolAccess.SOUND
private const val PUT_ON_ELSE = "The user has put on something else meanwhile, or stopped the session. Leave it at that"
private const val STOPPED = "The user has stopped this before it was done"
private const val DAY_MINUTES = 24 * 60

/** With these the model finds something out. After anything else it has done what it was asked to. */
private val LOOKS_UP = setOf(null, AgentDeed.SEARCH, AgentDeed.DISCOVER, AgentDeed.LIBRARY, AgentDeed.HISTORY, AgentDeed.LYRICS, AgentDeed.HELP)

/** What a wake does not do to the queue: jump to a song, and take out what the user has queued. */
private val NOT_UNASKED = setOf("play", "clear")

/** The model for the next message of a conversation: what was said, and the tools. */
internal typealias AskModel = suspend (messages: List<JsonObject>, tools: List<JsonObject>) -> Result<JsonObject>

@OptIn(ExperimentalTime::class)
internal class AgentChatImpl(
    /** The app's own: what the agent looks after goes on while no screen is there. */
    private val scope: CoroutineScope,
    private val ask: AskModel,
    /** Whom [ask] asks. */
    private val provider: Flow<String>,
    private val tools: AiToolsRepository,
    private val previews: AiPreviews,
    private val memory: AgentMemoryRepository,
    private val handler: MediaPlayerHandler,
    private val starter: QueueStarter,
    private val sources: AgentSources,
    /** What the user wants of it in every chat. */
    private val instructions: Flow<String>,
    private val now: () -> Long = { Clock.System.now().toEpochMilliseconds() },
) : AgentChat {
    private val _state = MutableStateFlow(AgentState())
    override val state: StateFlow<AgentState> = _state

    private val lastId = MutableStateFlow(0L)
    private val chat = MutableStateFlow(Chat())

    private fun newId() = lastId.updateAndGet { it + 1 }

    override fun send(text: String) = chat.value.send(text.trim())

    override fun stop() = chat.value.stop()

    override fun retry() = chat.value.retry()

    override fun newChat() {
        val old = chat.value
        // The new one first: what the old one still says then finds itself out of place.
        chat.value = Chat()
        _state.value = AgentState()
        old.end()
    }

    override fun changeRun() = chat.value.changeRun()

    override fun stopRun() = chat.value.stopRun()

    override fun seen() = _state.update { it.copy(isUnseen = false) }

    override fun play(
        lineId: Long,
        index: Int,
    ) = chat.value.play(lineId, index)

    override fun save(lineId: Long) = chat.value.save(lineId)

    override fun forget(lineId: Long) = chat.value.forget(lineId)

    /** Something the model works at. A wake comes from the app, and makes way for the user. */
    private class Turn(
        val isWake: Boolean,
        val job: Job,
    )

    /** One conversation, with everything that ends when the next one begins. */
    private inner class Chat {
        private val work =
            CoroutineScope(
                SupervisorJob(scope.coroutineContext[Job]) + Dispatchers.Default +
                    CoroutineExceptionHandler { _, error -> Logger.e(TAG, "The agent failed (${error::class.simpleName})", error) },
            )

        /** One turn at a time, and [history] and [news] belong to the one that has it. */
        private val turns = Mutex()
        private var history = emptyList<JsonObject>()

        /** Who was asked last, and what of the user's data the agent could read then. */
        private var toldTo: Pair<String, Set<AiToolAccess>>? = null

        /** Whether what the model is asked for right now has changed the queue. */
        private var hasEditedQueue = false

        /** The model has read something of the listening history here, or a memory of it, and what it notes down can come from that. */
        private var hasReadHistory = false

        /** An answer in [history] tells of it, which the model reads with the next request. */
        private var holdsHistory = false

        /** What a tool has said it cannot tell, while the model has neither searched the web nor done anything with what it found. */
        private var gap: String? = null
        private var hasSearched = false

        /** The answer that is held back for it, which is better than none when the model is not heard again. */
        private var heldBack: String? = null

        /** What played as this turn began, or what it has put on since: anything else is the user's, and no session takes its place. */
        private var playedByNow: String? = null

        /** The same for what was started: the queue shows that only once it is looked up. */
        private var startsByNow = 0

        /** The sleep timer the last session has set, by its number. Any other is the user's own. */
        private var timerSet = 0

        /** What the model was told then. */
        private var nudge = ""
        private val turn = MutableStateFlow<Turn?>(null)

        /** What happened without the model, told with the next message. */
        private val news = MutableStateFlow(emptyList<String>())
        private val keeper = MutableStateFlow<Keeper?>(null)

        private fun change(edit: (AgentState) -> AgentState) = _state.update { if (chat.value === this) edit(it) else it }

        private fun add(line: AgentLine) = change { it.copy(lines = it.lines + line) }

        private inline fun <reified T : AgentLine> line(id: Long): T? = _state.value.lines.firstOrNull { it.id == id } as? T

        fun send(text: String): Boolean {
            if (text.isEmpty()) return false
            val shown = previews.pending.value?.takeIf { it.from == AiCaller.AGENT }
            // No answer can be there before this line: it takes a request.
            val isHeard =
                if (shown != null) previews.answer(shown.id, AiPreviewAnswer(accepted = false, said = text)) else beginAnew { hear(text, playing()) }
            if (isHeard) add(AgentLine.Asked(newId(), text))
            return isHeard
        }

        fun retry() {
            if (_state.value.problem != null) begin { }
        }

        fun changeRun() {
            val run = _state.value.run ?: return
            beginAnew { hear(changeMessage(run.title, run.left())) }
        }

        fun stop() {
            turn.value?.takeUnless { it.isWake }?.job?.cancel()
        }

        fun end() {
            work.cancel()
        }

        /** With something else than what failed last, which only "Try again" takes up. */
        private fun beginAnew(say: () -> Unit): Boolean {
            val hasFailed = _state.value.problem != null
            return begin {
                if (hasFailed) history = history.stopped(STOPPED)
                say()
            }
        }

        /** Has the model work for the user, unless it does already. */
        private fun begin(say: () -> Unit): Boolean =
            start(isWake = false) {
                change { it.at(AgentDeed.THINK).copy(problem = null, said = null) }
                var result = "failed"
                try {
                    say()
                    result = if (converse()) "done" else _state.value.problem?.name?.lowercase() ?: result
                } catch (cancelled: CancellationException) {
                    result = "stopped"
                    history = history.stopped(STOPPED)
                    throw cancelled
                } finally {
                    history = history.closed(STOPPED)
                    // The provider's name alone: what follows it can be the address of a server of the user's own.
                    Telemetry.event("agent", "result" to result, "provider" to toldTo?.first.orEmpty().substringBefore(' '))
                }
            }

        /** Has the model see to its run, unless it is busy. What goes wrong here is not worth a word to the user. */
        private fun wake(
            message: String,
            speaks: Boolean = false,
            /** Told right before the model is asked: until then nothing has been spent. */
            onAsk: () -> Unit = {},
            /** No connection, the user came first, or the agent is off: what it was woken for is still to be done. */
            onVain: () -> Unit = {},
        ): Boolean {
            var isDone = false
            return start(isWake = true, onEnd = { if (!isDone) onVain() }) {
                if (!speaks && !offered(isWake = true, speaks = false).canAdd()) return@start
                // "Try again" goes on where the user's request failed, whatever happens to a run in the meantime.
                val failed = history.takeIf { _state.value.problem != null }
                val before = toldTo
                try {
                    if (failed != null) history = history.stopped(STOPPED)
                    hear(message)
                    isDone = converse(isWake = true, speaks = speaks, onAsk = onAsk)
                } finally {
                    val now = toldTo
                    history =
                        when {
                            // Unanswered it would stand before what the user says next.
                            failed == null -> if (isDone) history.closed(STOPPED) else history.stopped(STOPPED)
                            // When less may be read since, what was dropped for that does not come back.
                            before != null && now?.second?.containsAll(before.second) == false -> failed.asked()
                            now?.first == before?.first -> failed
                            else -> failed.plain()
                        }
                    // What it was woken for is done, whatever became of its last words. Again would add the same songs twice.
                    if (hasEditedQueue) isDone = true
                }
            }
        }

        private fun start(
            isWake: Boolean,
            onEnd: () -> Unit = {},
            work: suspend () -> Unit,
        ): Boolean {
            while (true) {
                val old = turn.value
                if (old?.job?.isActive == true && (isWake || !old.isWake)) return false
                val next = Turn(isWake, this.work.launch(start = CoroutineStart.LAZY) { turns.withLock { whileOn(work) } })
                if (turn.compareAndSet(old, next)) {
                    // Not from within: until the job is over nothing new is heard, and the user can say something as soon
                    // as this is told. One that has taken its place says for itself what it does.
                    if (!isWake) {
                        next.job.invokeOnCompletion {
                            if (turn.value.let { it === next || it?.isWake == true }) change { it.at(null).copy(isUnseen = true) }
                        }
                    }
                    next.job.invokeOnCompletion { onEnd() }
                    old?.job?.cancel()
                    next.job.start()
                    return true
                }
                next.job.cancel()
            }
        }

        /** Ends [work] when the agent is switched off, and with it a change that waits for the user. */
        private suspend fun whileOn(work: suspend () -> Unit) {
            if (!tools.settings.first().isAgentOn) return
            coroutineScope {
                val switch = launch { tools.settings.filterNot { it.isAgentOn }.collect { this@coroutineScope.cancel() } }
                work()
                switch.cancel()
            }
        }

        /** The user's last request alone, and not what the app has said after it. */
        private fun List<JsonObject>.asked() = filterNot { nudge.isNotEmpty() && it.words() == nudge }.lastAsked()

        /** What the user lets the agent do right now. */
        private suspend fun allowed(): Set<AiToolAccess> = tools.tools(AiCaller.AGENT).first().mapTo(HashSet()) { it.access }

        /**
         * What a tool has read does not go out again once it may not be read, which is also so when Kilo is chosen: the
         * answers of the agent can repeat it, so nothing before the last request is kept. The chat on screen stays. Answers
         * with what may be read now.
         */
        private suspend fun settleHistory(): Set<AiToolAccess> {
            val who = provider.first()
            val reads = allowed().intersect(READS)
            val before = toldTo
            toldTo = who to reads
            if (before != null && !reads.containsAll(before.second)) {
                history = history.asked()
                holdsHistory = false
                hasReadHistory = false
                // It can repeat what was read, and would come back into the history with the chat.
                heldBack = null
            } else if (before != null && who != before.first) {
                history = history.plain()
            }
            return reads
        }

        /** The song that plays, which "this song" means: the model need not ask for it first. */
        private fun playing(): String {
            val song = queue()?.playing ?: return ""
            val artists = song.artists.orEmpty().joinToString { it.name }
            return "; playing \"${song.title}\"${if (artists.isEmpty()) "" else " by $artists"}, song:${song.videoId}"
        }

        private fun hear(
            text: String,
            about: String = "",
        ) {
            val told = news.value
            news.update { it.drop(told.size) }
            val time = epochMillisToLocalDateTime(now())
            val clock = "(${time.dayOfWeek.name.lowercase()} ${time.date}, ${time.hour.pad()}:${time.minute.pad()}$about)"
            history = history.hearing((told.map { "$FROM_APP $it" } + "$clock $text").joinToString("\n"))
        }

        /** Asks the model until it has no more to do, and tells whether it came to that. A wake shows nothing of it, and only what it [speaks] is read. */
        private suspend fun converse(
            isWake: Boolean = false,
            speaks: Boolean = !isWake,
            onAsk: () -> Unit = {},
        ): Boolean {
            gap = null
            hasEditedQueue = false
            hasSearched = false
            heldBack = null
            playedByNow = queue()?.playlistName
            startsByNow = starter.count
            repeat(MAX_STEPS) { step ->
                if (!isWake) change { it.at(AgentDeed.THINK) }
                val known = memory.memories.first()
                val wanted = instructions.first()
                val offered = offered(isWake, speaks)
                if (isWake && !speaks && !offered.canAdd()) return false
                // The last thing before it goes out: from here on nothing waits for anything.
                if (step > 0) stopIfTakenAway(isWake && !speaks)
                val reads = settleHistory()
                val told = known.forWhoReads(reads)
                // What it notes down next can repeat any of that.
                if (holdsHistory || told.any { it.kind == AgentMemory.Kind.HEARD }) hasReadHistory = true
                val prompt = message("system", agentPrompt(told, wanted))
                if (step == 0) onAsk()
                val result = ask(listOf(prompt) + history.trimmed(), offered.map { it.toRequest() })
                stopIfTakenAway(isWake && !speaks)
                val answer =
                    result.getOrElse { error ->
                        val failure = error as? AgentFailure
                        Logger.w(TAG, "No answer (${failure?.problem ?: error::class.simpleName})")
                        if (giveHeldBack()) return true
                        if (!isWake) change { it.copy(problem = failure?.problem ?: AgentProblem.FAILED, said = failure?.message) }
                        return false
                    }.answering(::newId)
                val calls = answer.toolCalls()
                val words = answer.words()
                if (calls.isEmpty() && words.isEmpty()) {
                    if (giveHeldBack()) return true
                    // Not kept: asked again, a provider refuses a message with nothing in it.
                    if (!isWake) change { it.copy(problem = AgentProblem.FAILED, said = null) }
                    return false
                }
                history = history + answer
                val missing = gap
                if (calls.isEmpty() && missing != null && heldBack == null && !isWake && step < MAX_STEPS - 2) {
                    // Held back, once: models are quick to be content with what is next to the question.
                    heldBack = words
                    nudge = gapMessage(missing)
                    history = history.hearing(nudge)
                    return@repeat
                }
                if (words.isNotEmpty() && speaks) {
                    add(AgentLine.Said(newId(), words))
                    change { it.copy(isUnseen = true) }
                }
                if (calls.isEmpty()) return true
                if (step == MAX_STEPS - 1) {
                    // Nothing would tell what came of it any more.
                    history = history.closed("Not done: there were too many steps")
                    if (words.isNotEmpty()) return true
                    return@repeat
                }
                for (call in calls) {
                    val id = (call["id"] as? JsonPrimitive)?.contentOrNull ?: continue
                    history = history + toolMessage(id, use(call["function"] as? JsonObject, isWake, offered) + if (step == MAX_STEPS - 2) LAST_STEP else "")
                    stopIfTakenAway(isWake && !speaks)
                }
            }
            Logger.w(TAG, "Stopped after $MAX_STEPS steps")
            if (giveHeldBack()) return true
            if (!isWake) change { it.copy(problem = AgentProblem.FAILED, said = null) }
            return false
        }

        /** The answer that was held back is better than none. */
        private fun giveHeldBack(): Boolean {
            add(AgentLine.Said(newId(), heldBack ?: return false))
            // Unanswered it would stand before what the user says next.
            if (history.lastOrNull()?.words() == nudge) {
                history = history.dropLast(1)
            } else if (history.lastOrNull()?.role != "assistant") {
                history = history + message("assistant", heldBack.orEmpty())
            }
            return true
        }

        /** Nobody has asked for a wake. So it sees to the queue of its run and to nothing else, and once that is over it only looks and speaks. */
        /**
         * What the user takes away while the model thinks or a tool works, the provider included, ends the request as Stop does: what is done stays
         * done, and what was made of it is told to nobody. So it is for a wake that is [forQueue] once that is to stay as it is.
         */
        private suspend fun stopIfTakenAway(forQueue: Boolean) {
            val now = allowed()
            val isQueueLeft = !forQueue || AiToolAccess.QUEUE in now && !handler.sleepTimerState.value.atQueueEnd
            val (who, reads) = toldTo ?: return
            // Another provider would be asked the same again, without what the tools have done for it already.
            if (who == provider.first() && now.containsAll(reads) && isQueueLeft) return
            throw CancellationException("The user has taken away what it needs")
        }

        /** All a wake can do about the music is change what comes next, unless the user has taken that away or it is to end there. */
        private fun List<AiTool>.canAdd() = any { it.name == "edit_queue" } && !handler.sleepTimerState.value.atQueueEnd

        private suspend fun offered(
            isWake: Boolean,
            speaks: Boolean,
        ): List<AiTool> {
            val allowed = tools.tools(AiCaller.AGENT).first()
            val session = listOfNotNull(SESSION_TOOL.takeIf { allowed.any { it.access == AiToolAccess.PLAY } && !(isWake && speaks) })
            val unasked = if (speaks) AiToolAccess.DATA else AiToolAccess.DATA + AiToolAccess.QUEUE
            // What it notes down stands in the chat, to be taken back. What the user has kept is not its to throw away.
            val own = OWN_TOOLS.filterNot { isWake && it.name == FORGET }
            return allowed.filter { !isWake || it.access == AiToolAccess.LISTEN || it.access in unasked } + session + own + sources.tools
        }

        private suspend fun use(
            function: JsonObject?,
            isWake: Boolean,
            offered: List<AiTool>,
        ): String {
            val name = (function?.get("name") as? JsonPrimitive)?.contentOrNull.orEmpty()
            val given = function?.get("arguments")
            val arguments =
                given as? JsonObject
                    ?: runCatching { Json.parseToJsonElement((given as? JsonPrimitive)?.contentOrNull.orEmpty().ifBlank { "{}" }) as JsonObject }.getOrNull()
                    ?: return "Error: the arguments are no JSON object"
            // Without an argument these two only tell how it is.
            val deed = deedOf(name).takeUnless { arguments.isEmpty() && (it == AgentDeed.SOUND || it == AgentDeed.OUTPUT) }
            if (deed != null && !isWake) change { it.at(deed) }
            val before = queue()?.listTracks.orEmpty()
            val answer =
                try {
                    val own = ToolArguments(arguments)
                    val oversteps = name == "edit_queue" && (arguments["action"] as? JsonPrimitive)?.contentOrNull in NOT_UNASKED
                    if (isWake && (oversteps || offered.none { it.name == name })) fail("The user has not asked for that, so it cannot be done now")
                    when (name) {
                        SESSION -> {
                            // Asked now: the user can have changed the ticks while the model was thinking.
                            if (tools.tools(AiCaller.AGENT).first().none { it.access == AiToolAccess.PLAY }) fail("$NOT_ALLOWED. The user can tick \"Play music\" in SimpMusic: Settings, AI")
                            AiToolAnswer(session(own, isWake))
                        }
                        REMEMBER -> AiToolAnswer(remember(own))
                        FORGET -> AiToolAnswer(forget(own))
                        SEARCH_HELP -> AiToolAnswer(sources.searchHelp(own))
                        READ_HELP -> AiToolAnswer(sources.readHelp(own))
                        WEB_SEARCH -> AiToolAnswer(sources.searchWeb(own))
                        // What it adds unasked goes on for the session, and not into the music the user plays next.
                        else -> call(name, arguments, extendsQueue = isWake)
                    }
                } catch (failure: ToolFailure) {
                    if (name == WEB_SEARCH && !isWake) did(if (failure is NoWebKey) AgentDeed.WEB_NO_KEY else AgentDeed.WEB_FAILED)
                    AiToolAnswer(failure.message.orEmpty(), isError = true)
                }
            noteGap(name, deed, answer)
            // Not cut: what the user wants changed in a preview comes this way.
            if (answer.isError) return "Error: ${answer.text}"
            if (deed != null && deed != AgentDeed.PLAY && !isWake && answer.changes(deed)) did(deed)
            when (name) {
                "play", "start_radio" -> {
                    playedByNow = queue()?.playlistName
                    // Unless the user has put on something else while it filled.
                    if (!isWake) showSongs(filledQueue().takeIf { it?.playlistName == playedByNow })
                }
                "edit_queue" -> {
                    hasEditedQueue = true
                    noteQueue(before)
                }
            }
            return answer.text.take(LONGEST_ANSWER)
        }

        /**
         * The sound and the outputs can also only be looked at, and a playlist can have all of the songs already. What was
         * changed stands in the answer.
         */
        private fun AiToolAnswer.changes(deed: AgentDeed): Boolean {
            if (deed != AgentDeed.SOUND && deed != AgentDeed.OUTPUT && deed != AgentDeed.PLAYLIST) return true
            val told = runCatching { Json.parseToJsonElement(text) as? JsonObject }.getOrNull().orEmpty()
            if (deed == AgentDeed.PLAYLIST) return "already_there" !in told || (told["added"] as? JsonPrimitive)?.contentOrNull != "0"
            return "using" in told && "note" !in told || (told["before"] as? JsonObject)?.isNotEmpty() == true
        }

        private fun noteGap(
            tool: String,
            deed: AgentDeed?,
            answer: AiToolAnswer,
        ) {
            if (tool == WEB_SEARCH) hasSearched = true
            if (hasSearched || deed !in LOOKS_UP) {
                gap = null
            } else if (!answer.isError) {
                val said = runCatching { Json.parseToJsonElement(answer.text) as? JsonObject }.getOrNull()?.get(NOT_KNOWN) as? JsonPrimitive
                said?.contentOrNull?.let { gap = it }
            }
        }

        /**
         * Has one of the app's tools do something. Once the user has stopped this turn, whatever of it has not begun stays
         * undone. A turn that has come to its own end stops nothing: a long change to a playlist goes on after the answer.
         */
        private suspend fun call(
            name: String,
            arguments: JsonObject,
            caller: String = LABEL,
            extendsQueue: Boolean = false,
            isWanted: () -> Boolean = { true },
        ): AiToolAnswer {
            // Also a jump within the queue: what the user has put on can still be loading, or be the queue by now.
            val action = (arguments["action"] as? JsonPrimitive)?.contentOrNull
            val jumps = name == "edit_queue" && action == "play" || name == "playback_control" && (action == "next" || action == "previous")
            val starts = name == "play" || name == "start_radio" || jumps
            // It would end what the user has chosen after asking for this.
            if (starts && starter.count != startsByNow) return AiToolAnswer(PUT_ON_ELSE, isError = true)
            val turn = currentCoroutineContext()[Job]
            // What goes on after the answer is not what the agent does by then.
            var isAsked = true
            val answer =
                try {
                    tools.call(
                        name,
                        arguments,
                        caller,
                        AiCaller.AGENT,
                        stillOpen = { chat.value === this && turn?.isCancelled != true && isWanted() },
                        extendsQueue = extendsQueue,
                        onAdded = { done, total -> change { if (isAsked && it.isWorking) it.copy(adding = AgentAdding(done, total)) else it } },
                    )
                } finally {
                    isAsked = false
                }
            answer.startedAs?.let { startsByNow = it }
            if (answer.tellsHistory) {
                holdsHistory = true
                toldTo = toldTo?.let { (who, reads) -> who to reads + AiToolAccess.HISTORY }
            }
            return answer
        }

        private fun AgentState.at(deed: AgentDeed?) = copy(doing = deed, adding = null)

        /** The same thing done several times in a row is one line. */
        private fun did(deed: AgentDeed) =
            change { now ->
                if ((now.lines.lastOrNull() as? AgentLine.Did)?.deed == deed) now else now.copy(lines = now.lines + AgentLine.Did(newId(), deed))
            }

        private fun queue(): QueueData.Data? = handler.queueData.value?.data

        /** The queue once the songs behind the first one are there too: the player starts with that and then takes in the others. */
        private suspend fun filledQueue(songs: Int = 2): QueueData.Data? {
            repeat(FILLS_WITHIN) {
                val size = queue()?.listTracks?.size ?: 0
                delay(FILLS_STEP_MS)
                if (size >= songs && queue()?.listTracks?.size == size) return queue()
            }
            return queue()
        }

        private fun showSongs(queue: QueueData.Data?) {
            if (queue == null) return
            val songs = (listOfNotNull(queue.playing) + queue.upcoming).take(SONGS_SHOWN)
            if (songs.isNotEmpty()) add(AgentLine.Songs(newId(), queue.playlistName.orEmpty(), songs))
        }

        // ---- What it remembers

        /** Without what was kept after the history was read, for who may not read that. */
        private fun List<AgentMemory>.forWhoReads(reads: Set<AiToolAccess>) =
            filter { it.kind != AgentMemory.Kind.HEARD || AiToolAccess.HISTORY in reads }

        /** What the model knows of. */
        private suspend fun told(): List<AgentMemory> = memory.memories.first().forWhoReads(toldTo?.second.orEmpty())

        private suspend fun remember(arguments: ToolArguments): String {
            val asked = arguments.word("kind", MEMORY_KINDS).required("kind") == "asked"
            val kind = if (hasReadHistory) AgentMemory.Kind.HEARD else if (asked) AgentMemory.Kind.ASKED else AgentMemory.Kind.LIKES
            val text = arguments.text("text", LONGEST_MEMORY).required("text")
            if (told().any { it.text.equals(text, ignoreCase = true) }) return "You remember that already"
            if (memory.memories.first().size >= MOST_MEMORIES) fail("There is room for $MOST_MEMORIES things. Forget one that matters less first")
            val id = memory.add(kind, text)
            add(AgentLine.Remembered(newId(), AgentMemory(id, kind, text, now())))
            return "Remembered as $id"
        }

        private suspend fun forget(arguments: ToolArguments): String {
            val id = arguments.whole("id", 1..Int.MAX_VALUE).required("id").toLong()
            if (told().none { it.id == id }) fail("You remember nothing under $id")
            memory.remove(id)
            return "Forgotten"
        }

        fun forget(lineId: Long) {
            val line = line<AgentLine.Remembered>(lineId)?.takeUnless { it.isUndone } ?: return
            change { now -> now.copy(lines = now.lines.map { if (it.id == lineId) line.copy(isUndone = true) else it }) }
            news.update { it + "The user took back what you remembered as ${line.memory.id}" }
            // Also when a new chat begins right after.
            scope.launch { memory.remove(line.memory.id) }
        }

        // ---- Buttons under a line

        fun play(
            lineId: Long,
            index: Int,
        ) {
            val line = line<AgentLine.Songs>(lineId) ?: return
            val song = line.songs.getOrNull(index) ?: return
            work.launch(Dispatchers.Main) {
                val row = queue()?.reachable.orEmpty().firstOrNull { it.rowId != 0L && it.rowId == song.rowId }
                if (row != null) {
                    // As a click on its row of the queue.
                    starter.cancel()
                    handler.playQueueRow(row.rowId)
                } else {
                    starter.start { list(ListStart(line.songs, index, null, line.name, ListStart.Kind.PLAYLIST, null)) }
                }
            }
        }

        fun save(lineId: Long) {
            // Told as saved from the first press on: a second one would make a second playlist.
            val (name, songs) =
                when (val line = setSaved(lineId, true)) {
                    is AgentLine.Songs -> if (line.isSaved) return else line.name to line.songs
                    is AgentLine.Run -> if (line.isSaved) return else line.run.title to line.run.played
                    else -> return
                }
            work.launch {
                var playlist: String? = null
                for (some in songs.map { "song:${it.videoId}" }.distinct().chunked(SESSION_SONGS)) {
                    val order =
                        buildJsonObject {
                            put("action", if (playlist == null) "create" else "add")
                            put("ids", texts(some))
                            if (playlist == null) put("name", name.ifBlank { LABEL }) else put("id", playlist)
                        }
                    // The user has pressed the button for it, which needs neither a tick nor a look at it before.
                    val answer =
                        tools.call(
                            "edit_playlist", order, LABEL, AiCaller.AGENT,
                            granted = setOf(AiToolAccess.PLAYLISTS, AiToolAccess.LIBRARY), agreed = true,
                        )
                    if (answer.isError) {
                        Logger.w(TAG, "A playlist was not saved: ${answer.text}")
                        break
                    }
                    playlist = ((Json.parseToJsonElement(answer.text) as? JsonObject)?.get("id") as? JsonPrimitive)?.contentOrNull ?: break
                }
                if (playlist == null) setSaved(lineId, false)
            }
        }

        /** Answers with the line as it was before. */
        private fun setSaved(
            lineId: Long,
            isSaved: Boolean,
        ): AgentLine? {
            var before: AgentLine? = null
            change { now ->
                before = now.lines.firstOrNull { it.id == lineId }
                now.copy(
                    lines =
                        now.lines.map {
                            when {
                                it.id != lineId -> it
                                it is AgentLine.Songs -> it.copy(isSaved = isSaved)
                                it is AgentLine.Run -> it.copy(isSaved = isSaved)
                                else -> it
                            }
                        },
                )
            }
            return before
        }

        // ---- The run it looks after

        private suspend fun session(
            arguments: ToolArguments,
            isWake: Boolean,
        ): String {
            val note = arguments.text("note", LONGEST_NOTE)
            val action = arguments.word("action", SESSION_ACTIONS).required("action")
            val run = _state.value.run
            if (isWake && (action != "update" || arguments["ids"] != null || arguments["until"] != null)) {
                fail("The user has not asked for that. Now only the title and the note can change, and what comes next with edit_queue")
            }
            if (action == "end") {
                endRun(run ?: fail("There is no session"))
                return if (run.until == null) "Ended. The music plays on" else "Ended. The music plays on, and the sleep timer still stops it"
            }
            val isNew = action == "begin"
            if (!isNew && run == null) fail("There is no session to update. Use begin")
            // As the tools write the name of who calls them, which is what the queue is called.
            val title = arguments.text("title", LONGEST_TITLE)?.filterNot { it.isISOControl() }?.trim()?.ifEmpty { null }
            val until = arguments.text("until", 5)?.let(::timeOf)
            val ids = arguments.songs("ids", SESSION_SONGS).orEmpty()
            // One song alone would begin its own radio, which is no session.
            if (ids.size < SESSION_AT_LEAST && (isNew || ids.isNotEmpty())) fail("A session begins with at least 10 songs in ids")

            val name = title ?: run?.title ?: fail("title is missing")
            val watching = keeper.value
            var notFound: JsonElement? = null
            if (ids.isNotEmpty()) {
                // The new music takes its place.
                val last = watching?.last()
                watching?.isPaused = true
                var plays = false
                try {
                    // The queue is called what the tools call the caller.
                    // The timer can end the session, and with it the music, while the songs are looked up.
                    // So can the user, with something else that they put on. It is told by its name: a queue that Endless
                    // queue adds to gets another id.
                    val isWanted = { (isNew || _state.value.run?.id == run?.id) && queue()?.playlistName.let { it == playedByNow || it == name } }
                    val answer = call("play", buildJsonObject { put("ids", texts(ids.map { "song:$it" })) }, caller = name, isWanted = isWanted)
                    if (answer.isError) fail(if (isWanted()) answer.text else PUT_ON_ELSE)
                    plays = true
                    playedByNow = name
                    notFound = (Json.parseToJsonElement(answer.text) as? JsonObject)?.get("not_found")
                } finally {
                    if (!plays) watching?.resume()
                }
                // The one before has nothing left to look after. An update goes on with the new queue.
                if (isNew) {
                    run?.let { endRun(it, last) }
                } else {
                    changeRun(run!!.id) { it.copy(played = it.played + listOfNotNull(last)) }
                    watching?.follow(name)
                }
            }
            if (until != null) {
                // It would end what the user has put on instead.
                val isWanted = { starter.count == startsByNow && (isNew || _state.value.run?.id == run?.id) }
                val order =
                    buildJsonObject {
                        put("action", "sleep")
                        // Counted only now: until the music plays some of the time is gone.
                        put("value", buildJsonObject { put("minutes", ((until - now()) / 60_000.0).roundToInt().coerceAtLeast(1)) })
                    }
                call("playback_control", order, isWanted = isWanted).takeIf { it.isError }?.let { fail(if (isWanted()) it.text else PUT_ON_ELSE) }
                timerSet = handler.sleepTimerState.value.id
            } else if (isNew && timerSet != 0) {
                // The timer the session before has set would end this one. In one step with the look at it, as the user can set another.
                withContext(Dispatchers.Main) { if (handler.sleepTimerState.value.id == timerSet) handler.sleepStop() }
                timerSet = 0
            }
            // The user can have put on something else in the meantime.
            // Stopped while it fills, the session is still there with the music it has put on.
            val queue = if (ids.isEmpty()) queue() else withContext(NonCancellable) { filledQueue(ids.size) }?.takeIf { it.playlistName == name }
            val songs = queue?.listTracks.orEmpty()
            val event =
                if (ids.isEmpty()) {
                    note?.let { AgentRunEvent(now(), AgentRunEvent.Kind.NOTE, note = it) }
                } else {
                    AgentRunEvent(now(), AgentRunEvent.Kind.QUEUED, songs.size, note, songs.covers())
                }
            if (isNew) {
                beginRun(AgentRun(newId(), name, now(), until, listOfNotNull(event)))
                if (!isWake) showSongs(queue)
            } else {
                changeRun(run!!.id) { it.copy(title = name, until = until ?: it.until, events = it.events + listOfNotNull(event)) }
            }
            val done = if (isNew) "The session has begun. SimpMusic tells you when it needs you" else "Done"
            return if (notFound == null) done else "$done. Not found, so add others for them with edit_queue: $notFound"
        }

        private fun beginRun(run: AgentRun) {
            change { it.copy(run = run, lines = it.lines + AgentLine.Run(newId(), run)) }
            val next = Keeper(run.id)
            keeper.value = next
            next.follow(run.title)
            next.start(setsTimer = run.until != null)
        }

        private fun changeRun(
            id: Long,
            edit: (AgentRun) -> AgentRun,
        ) = change { now ->
            now.copy(
                run = now.run?.let { if (it.id == id) edit(it) else it },
                lines = now.lines.map { if (it is AgentLine.Run && it.run.id == id) it.copy(run = edit(it.run)) else it },
            )
        }

        /** [last] is the song it ends in. */
        private fun endRun(
            run: AgentRun,
            last: Track? = keeper.value?.takeIf { it.id == run.id }?.last(),
        ) {
            keeper.value?.takeIf { it.id == run.id }?.let {
                it.end()
                keeper.value = null
            }
            changeRun(run.id) { it.copy(endedAt = now(), played = it.played + listOfNotNull(last)) }
            change { it.copy(run = it.run?.takeUnless { now -> now.id == run.id }) }
        }

        fun stopRun() {
            val run = _state.value.run ?: return
            // What the model does right now could bring the music back.
            turn.value?.job?.cancel()
            starter.cancel()
            endRun(run)
            news.update { it + "The user has stopped the session \"${run.title}\"" }
            work.launch(Dispatchers.Main) {
                handler.sleepStop()
                handler.player.pause()
            }
        }

        /** What was added to the queue and taken out of it since it was [before], for the run that goes on. */
        private fun noteQueue(before: List<Track>) {
            val run = _state.value.run ?: return
            val after = queue()?.listTracks.orEmpty()
            val were = before.mapTo(HashSet()) { it.rowId }
            val are = after.mapTo(HashSet()) { it.rowId }
            val events =
                listOf(
                    AgentRunEvent.Kind.REMOVED to before.filterNot { it.rowId in are },
                    AgentRunEvent.Kind.ADDED to after.filterNot { it.rowId in were },
                ).filter { (_, songs) -> songs.isNotEmpty() }.map { (kind, songs) -> AgentRunEvent(now(), kind, songs.size, covers = songs.covers()) }
            if (events.isNotEmpty()) changeRun(run.id) { it.copy(events = it.events + events) }
        }

        private fun AgentRun.left(): String? = until?.let { ", which ends in ${((it - now()) / 60_000).coerceAtLeast(0)} minutes" }

        /** Watches what the user does with the music of one run, and wakes the model when it should do something about it. */
        private inner class Keeper(
            val id: Long,
        ) {
            private val watching = Job(work.coroutineContext[Job])

            /** One thing after another: everything below belongs to this, except [isPaused]. [last] only looks at it. */
            private val here = CoroutineScope(work.coroutineContext + watching + Dispatchers.Default.limitedParallelism(1))
            private val watch = RunWatch()
            private var queueName: String? = null

            @Volatile
            private var playing: Track? = null

            /** What is there does not last. */
            private var needsSongs = false

            /** Skipped lately, and the model has not been told. */
            private var unwanted = emptyList<Track>()

            /** The songs that were left last, as [watch] looks at them, and whether each was skipped. */
            private var lately = emptyList<Pair<Track, Boolean>>()
            private var skippedInAll = emptyList<Track>()
            private var lastWake = 0L
            private var wakes = 0

            /** Set while the run's own music is exchanged, which is no other music. */
            @Volatile
            var isPaused = false

            /** The queue called [name] is this run's. When it is not there any more, the user plays something else already. */
            fun follow(name: String) {
                here.launch {
                    queueName = name
                    playing = queue()?.takeIf { it.playlistName == name }?.playing
                    watch.onBegin(now())
                    unwanted = emptyList()
                    isPaused = false
                    // The queue can be short from the start, when songs were not found.
                    onQueue()
                }
            }

            fun start(setsTimer: Boolean) {
                here.launch { handler.simpleMediaState.filterIsInstance<SimpleMediaState.Progress>().collect { watch.onPosition(now(), it.progress) } }
                here.launch {
                    handler.queueData
                        .map { Triple(it?.data?.playingRowId, it?.data?.playlistName, it?.data?.left()) }
                        .distinctUntilChanged()
                        .drop(1)
                        .collect { onQueue() }
                }
                here.launch {
                    while (true) {
                        delay(ASKS_AGAIN_MS)
                        if (needsSongs || unwanted.isNotEmpty()) onQueue()
                    }
                }
                // One that has run out before is no end of this run.
                val isOld = !setsTimer && handler.sleepTimerState.value.isDone
                here.launch { handler.sleepTimerState.drop(if (isOld) 1 else 0).collect { onTimer(it.isDone, it.timeRemaining) } }
            }

            fun end() = watching.cancel()

            /** The run keeps its music. What the user has put on in the meantime was not looked at. */
            fun resume() {
                here.launch {
                    isPaused = false
                    onQueue()
                }
            }

            /** The song that plays now, if it would be no skip to leave it: that one was heard as well. */
            fun last(): Track? = playing?.takeUnless { watch.isSkip(it.lengthMs()) }

            private fun onQueue() {
                // As it is now, not as it was when this was told: the run can have changed it since.
                val queue = queue()
                if (isPaused || queue == null) return
                val run = _state.value.run?.takeIf { it.id == id } ?: return
                if (queue.playlistName != queueName) {
                    news.update { it + "The user plays something else now, so the session \"${run.title}\" is over" }
                    endRun(run)
                    // What it is about to do was meant for the music that is gone.
                    turn.value?.takeIf { it.isWake }?.job?.cancel()
                    return
                }
                val left = playing
                playing = queue.playing
                if (left?.rowId != playing?.rowId) {
                    if (left != null) onLeft(run, left)
                    watch.onBegin(now())
                }
                if (playing == null) return
                adapt(run)
                lookAhead(run, queue)
            }

            private fun onLeft(
                run: AgentRun,
                song: Track,
            ) {
                val isSkip = watch.onLeft(song.lengthMs())
                lately = (lately + (song to isSkip)).takeLast(LOOKED_AT)
                if (!isSkip) {
                    changeRun(id) { it.copy(played = it.played + song) }
                    return
                }
                skippedInAll = skippedInAll + song
                if (!watch.isWrong()) return
                val skipped = lately.filter { it.second }.map { it.first }
                lately = emptyList()
                unwanted = unwanted + skipped
                changeRun(id) { it.copy(events = it.events + AgentRunEvent(now(), AgentRunEvent.Kind.SKIPPED, skipped.size, covers = skipped.covers())) }
            }

            private fun adapt(run: AgentRun) {
                val skipped = unwanted
                if (skipped.isEmpty() || endsWithQueue || !isRested()) return
                val message = skippedMessage(run.title, skipped.map { it.named() }, run.left())
                if (wakeUp(message) { unwanted = skipped + unwanted }) unwanted = emptyList()
            }

            private fun lookAhead(
                run: AgentRun,
                queue: QueueData.Data,
            ) {
                val left = queue.left()
                val isEnough = endsWithQueue || run.until?.let { it - now() <= queue.lasts() } == true
                // Looked at again every few seconds for as long as it is so: the model can have found nothing.
                needsSongs = left <= FEW_SONGS && !isEnough
                if (needsSongs && isRested()) wakeUp(lowMessage(run.title, left, run.left()))
            }

            /** What Endless queue adds does not count: it is there for the case that the model cannot be asked. */
            private fun QueueData.Data.ownUpcoming() = upcoming.filter { it.queueSource != QueueSource.RECOMMENDED }

            private fun QueueData.Data.left() = ownUpcoming().size

            /** For how long it plays on by itself, in ms. */
            private fun QueueData.Data.lasts() = watch.left(playing.lengthMs()) + ownUpcoming().sumOf { it.lengthMs() }

            private fun Track?.lengthMs() = (this?.durationSeconds ?: 0) * 1_000L

            /** The user wants the music to stop when this queue is through. */
            private val endsWithQueue get() = handler.sleepTimerState.value.atQueueEnd

            private fun isRested() = wakes < MOST_WAKES && now() - lastWake >= WAKE_REST.inWholeMilliseconds

            private fun wakeUp(
                message: String,
                onVain: () -> Unit = {},
            ): Boolean {
                val onAsk: () -> Unit = {
                    here.launch {
                        lastWake = now()
                        wakes++
                    }
                }
                return wake(message, onAsk = onAsk) { here.launch { onVain() } }
            }

            private fun onTimer(
                isDone: Boolean,
                minutes: Int,
            ) {
                val run = _state.value.run?.takeIf { it.id == id } ?: return
                if (!isDone) {
                    // The user can change the timer, or switch it off.
                    val until = if (minutes > 0) now() + minutes * 60_000L else null
                    if (until == null || run.until == null || abs(until - run.until!!) > 90_000) changeRun(id) { it.copy(until = until) }
                    // What was enough until then can be too little now.
                    onQueue()
                    return
                }
                val last = last()
                val played = run.played.size + if (last == null) 0 else 1
                endRun(run, last)
                // What it is about to do was meant for a session that is over.
                turn.value?.takeIf { it.isWake }?.job?.cancel()
                if (!wake(overMessage(run.title, played, skippedInAll.map { it.named() }), speaks = true)) {
                    news.update { it + "The session \"${run.title}\" has come to its end and the music has stopped" }
                }
            }
        }
    }

    /** When it is [clock] next, today or tomorrow. */
    private fun timeOf(clock: String): Long {
        val (hour, minute) =
            Regex("(\\d{1,2}):(\\d{2})").matchEntire(clock)?.destructured?.let { (hour, minute) -> hour.toInt() to minute.toInt() }
                ?.takeIf { (hour, minute) -> hour < 24 && minute < 60 }
                ?: fail("until takes a time like 23:00")
        val now = now()
        val time = epochMillisToLocalDateTime(now)
        val minutes = (hour * 60 + minute - time.hour * 60 - time.minute + DAY_MINUTES) % DAY_MINUTES
        if (minutes !in 1..LONGEST_RUN_MINUTES) fail("until can be at most 10 hours from now, and it is ${time.hour.pad()}:${time.minute.pad()}")
        return now - now % 60_000 + minutes * 60_000L
    }

    private fun Track.named() = "\"$title\" by ${artists.orEmpty().joinToString { it.name }}"

    private fun Int.pad() = toString().padStart(2, '0')

    private fun List<Track>.covers(): List<String> = mapNotNull { it.thumbnails?.lastOrNull()?.url }.distinct().take(COVERS)
}
