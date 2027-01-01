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
import com.maxrave.data.aitools.aiTool
import com.maxrave.data.aitools.fail
import com.maxrave.data.aitools.required
import com.maxrave.data.aitools.takesText
import com.maxrave.domain.data.model.aitools.AiTool
import com.maxrave.domain.data.model.aitools.AiToolAccess
import com.maxrave.logger.Logger
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.simpmusic.aiservice.LookupFailure
import org.simpmusic.aiservice.WebPage

internal const val SEARCH_HELP = "search_help"
internal const val READ_HELP = "read_help"
internal const val WEB_SEARCH = "web_search"

private const val TAG = "Agent"
private const val LONGEST_QUERY = 200
private const val LONGEST_ADDRESS = 300

/** How much of a page of the documentation goes to the model, on the user's own key: the longest has 40,000 characters. */
private const val LONGEST_HELP = 6_000
private const val LONGEST_PASSAGES = 1_500

private val HELP_TOOLS =
    listOf(
        aiTool(
            SEARCH_HELP,
            "Search the help of SimpMusic",
            "Find the pages of SimpMusic's documentation that say how to do something in the app, or what a setting is for. Read the best one with $READ_HELP.",
            AiToolAccess.LISTEN,
            readOnly = true,
            takes = mapOf("query" to takesText("What to look for, in English")),
            required = listOf("query"),
        ),
        aiTool(
            READ_HELP,
            "Read the help of SimpMusic",
            "Read a page of SimpMusic's documentation: of a long one, the parts about what is asked.",
            AiToolAccess.LISTEN,
            readOnly = true,
            takes =
                mapOf(
                    "url" to takesText("The address of the page, out of $SEARCH_HELP"),
                    "about" to takesText("What to look for in it, in a few English words"),
                ),
            required = listOf("url", "about"),
        ),
    )

private val WEB_TOOL =
    aiTool(
        WEB_SEARCH,
        "Search the web",
        "Search the web. SimpMusic itself holds music to play and a few figures about single songs. What the world knows about music is found here: artists, their styles and their story, " +
            "releases, credits, meanings, films, news, tours and awards. Gives pages with the passages that go with the question.",
        AiToolAccess.LISTEN,
        readOnly = true,
        takes = mapOf("query" to takesText("What to look for, with the names in it, best in English")),
        required = listOf("query"),
    )

/** The web takes a key of the user's own, and there is none. */
internal class NoWebKey : ToolFailure("The web cannot be searched yet: it takes an Exa API key of the user's own, which they can add in SimpMusic: Settings, AI")

/**
 * What the agent looks up outside of the app. The web takes a key of the user's own. Without one the tool is there all the
 * same and says so, for the agent to tell the user what it would take.
 */
internal class AgentSources(
    private val docs: suspend (tool: String, arguments: JsonObject) -> String,
    private val web: suspend (key: String, query: String) -> List<WebPage>,
    private val webKey: Flow<String>,
) {
    /** Pages that were read already, for as long as the app runs. */
    private val pages = MutableStateFlow(emptyMap<String, String>())

    val tools: List<AiTool> = HELP_TOOLS + WEB_TOOL

    suspend fun searchHelp(arguments: ToolArguments): String = askDocs("search", "query", arguments.text("query", LONGEST_QUERY).required("query"))

    suspend fun readHelp(arguments: ToolArguments): String {
        val url = arguments.text("url", LONGEST_ADDRESS).required("url")
        val about = arguments.text("about", LONGEST_QUERY).required("about")
        val page = pages.value[url] ?: askDocs("get_page", "url", url).also { read -> pages.update { it + (url to read) } }
        return excerpt(page, about, LONGEST_HELP)
    }

    suspend fun searchWeb(arguments: ToolArguments): String {
        val query = arguments.text("query", LONGEST_QUERY).required("query")
        val key = webKey.first().ifBlank { throw NoWebKey() }
        val found =
            try {
                web(key, query)
            } catch (failure: LookupFailure) {
                Logger.w(TAG, "The web was not searched (${failure.status ?: failure.cause?.let { it::class.simpleName }})")
                fail(
                    when (failure.status) {
                        401, 403 -> "Exa refused the user's key. It can be changed in SimpMusic: Settings, AI, \"Exa API key\""
                        402 -> "The credits of the user's Exa key are used up. More are at dashboard.exa.ai"
                        429 -> "The web was searched too often in a short time. It works again in a moment"
                        else -> "The web cannot be searched right now"
                    },
                )
            }
        Logger.i(TAG, "Searched the web, ${found.size} pages")
        if (found.isEmpty()) return "Nothing was found"
        return JsonArray(
            found.map { page ->
                buildJsonObject {
                    put("title", page.title)
                    put("url", page.url)
                    page.date?.let { put("date", it) }
                    put("text", page.passages.joinToString("\n").take(LONGEST_PASSAGES))
                }
            },
        ).toString()
    }

    private suspend fun askDocs(
        tool: String,
        name: String,
        value: String,
    ): String =
        try {
            docs(tool, JsonObject(mapOf(name to JsonPrimitive(value))))
        } catch (_: LookupFailure) {
            fail("The documentation cannot be reached right now. The user finds it at https://www.simpmusic.org/docs")
        }
}

private val SCREENSHOT = Regex("<ScreenshotNote[\\s\\S]*?</ScreenshotNote>")
private val ANCHOR = Regex("""(?m)^(#+ .*?) \[#[^\]]*]$""")
private val PADDING = Regex("[ \\t]{2,}")
private val RULER = Regex("-{4,}")
private val EMPTY_LINES = Regex("\\n{3,}")
private val PART = Regex("(?m)^(?=#{2,3} )")
private val NO_LETTER = Regex("""[^\p{L}\p{N}]+""")

/** Say nothing about what is looked for. */
private val COMMON = setOf("how", "the", "can", "for", "and", "with", "what", "where", "does", "app", "simpmusic", "use", "from", "not", "when", "that", "this", "you", "are")

/** How much of a word has to be the same: "romanize" finds "Romanization". */
private const val STEM = 5

/** Without what only the site makes use of, and the columns of its tables, which are filled up with spaces. */
private fun String.compact(): String =
    replace(SCREENSHOT, "")
        .replace(ANCHOR, "$1")
        .replace("&#x2A;", "*")
        .replace(PADDING, " ")
        .replace(RULER, "---")
        .replace(EMPTY_LINES, "\n\n")
        .trim()

private fun String.wordsIn(): Set<String> = lowercase().split(NO_LETTER).filterTo(HashSet()) { it.length > 2 && it !in COMMON }

private fun Set<String>.has(word: String) = any { it.startsWith(word.take(STEM)) }

/** All of a short [page], and of a long one the parts that go with [about], with the names of the others. */
internal fun excerpt(
    page: String,
    about: String,
    most: Int,
): String {
    val text = page.compact()
    if (text.length <= most) return text
    // What stands before the first heading only says what the page is.
    val parts = text.split(PART).drop(1)
    val wanted = about.wordsIn()
    val scores =
        parts.map { part ->
            val head = part.substringBefore('\n').wordsIn()
            val body = part.substringAfter('\n', "").wordsIn()
            wanted.sumOf { word -> (if (head.has(word)) 3 else 0) + (if (body.has(word)) 1 else 0).toInt() }
        }
    val best = scores.maxOrNull() ?: 0
    var left = most
    val shown = mutableSetOf<Int>()
    if (best > 0) {
        for (index in parts.indices.sortedByDescending { scores[it] }) {
            // Half as good as the best is only a word in passing.
            if (scores[index] * 2 < best || shown.isNotEmpty() && parts[index].length > left) continue
            shown += index
            left -= parts[index].length
        }
    }
    val others = parts.filterIndexed { index, _ -> index !in shown }.joinToString("; ") { it.substringBefore('\n').trimStart('#', ' ') }
    return (shown.sorted().map { parts[it].trim().take(most) } + "Other parts of this page: $others").joinToString("\n\n")
}
