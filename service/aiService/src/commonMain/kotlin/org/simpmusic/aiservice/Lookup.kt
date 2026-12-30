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

import com.maxrave.ktorext.getEngine
import io.ktor.client.HttpClient
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.request.HttpRequestBuilder
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.contentType
import io.ktor.http.isSuccess
import kotlin.coroutines.cancellation.CancellationException
import kotlin.time.Duration.Companion.seconds
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject

/** Without the www the server sends elsewhere, and what was asked is lost on the way. */
private const val DOCS_URL = "https://www.simpmusic.org/api/mcp"
private const val EXA_URL = "https://api.exa.ai/search"
private const val WEB_PAGES = 5

/** A page of the web, with what in it goes with the question. */
data class WebPage(
    val title: String,
    val url: String,
    val date: String?,
    val passages: List<String>,
)

/** No answer. [status] is null when nobody gave one. */
class LookupFailure(
    val status: Int?,
    cause: Throwable? = null,
) : Exception("Looked up in vain: ${status ?: "no answer"}", cause)

/** Where the agent looks things up: SimpMusic's own documentation, and the web with the user's own Exa key. */
class Lookup {
    private val client by lazy {
        HttpClient(getEngine()) {
            install(HttpTimeout) {
                connectTimeoutMillis = 10.seconds.inWholeMilliseconds
                requestTimeoutMillis = 25.seconds.inWholeMilliseconds
                socketTimeoutMillis = 25.seconds.inWholeMilliseconds
            }
        }
    }

    /** What a [tool] of the documentation's MCP server answers. It keeps no sessions, so nothing has to be said before. */
    suspend fun docs(
        tool: String,
        arguments: JsonObject,
    ): String {
        val body =
            buildJsonObject {
                put("jsonrpc", "2.0")
                put("id", 1)
                put("method", "tools/call")
                putJsonObject("params") {
                    put("name", tool)
                    put("arguments", arguments)
                }
            }
        return read(DOCS_URL, body, ::parseDocsAnswer) {
            header(HttpHeaders.Accept, "application/json, text/event-stream")
        }
    }

    suspend fun web(
        apiKey: String,
        query: String,
    ): List<WebPage> {
        val body =
            buildJsonObject {
                put("query", query)
                put("type", "auto")
                put("numResults", WEB_PAGES)
                putJsonObject("contents") { put("highlights", true) }
            }
        return read(EXA_URL, body, ::parseWebPages) { header("x-api-key", apiKey) }
    }

    private suspend fun <T> read(
        url: String,
        body: JsonObject,
        parse: (String) -> T,
        more: HttpRequestBuilder.() -> Unit,
    ): T {
        try {
            val response =
                client.post(url) {
                    contentType(ContentType.Application.Json)
                    more()
                    setBody(body.toString())
                }
            if (!response.status.isSuccess()) throw LookupFailure(response.status.value)
            return parse(response.bodyAsText())
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: LookupFailure) {
            throw failure
        } catch (error: Exception) {
            throw LookupFailure(status = null, cause = error)
        }
    }
}

private fun JsonObject.text(name: String) = (get(name) as? JsonPrimitive)?.contentOrNull?.trim()?.takeIf { it.isNotEmpty() }

/** The words of an answer over MCP, which comes as an event or as it is. */
internal fun parseDocsAnswer(body: String): String {
    val answer = body.lineSequence().firstOrNull { it.startsWith("data:") }?.removePrefix("data:") ?: body
    val result = checkNotNull(Json.parseToJsonElement(answer).jsonObject["result"] as? JsonObject) { "The documentation answered with an error" }
    check((result["isError"] as? JsonPrimitive)?.booleanOrNull != true) { "The documentation refused the question" }
    return (result["content"] as? JsonArray).orEmpty().mapNotNull { (it as? JsonObject)?.text("text") }.joinToString("\n")
}

internal fun parseWebPages(body: String): List<WebPage> =
    (Json.parseToJsonElement(body).jsonObject["results"] as? JsonArray).orEmpty().mapNotNull { page ->
        val found = page as? JsonObject ?: return@mapNotNull null
        val url = found.text("url") ?: return@mapNotNull null
        WebPage(
            title = found.text("title") ?: url,
            url = url,
            date = found.text("publishedDate")?.take(DATE_LENGTH),
            passages = (found["highlights"] as? JsonArray).orEmpty().mapNotNull { (it as? JsonPrimitive)?.contentOrNull?.trim()?.takeIf(String::isNotEmpty) },
        )
    }

/** Of "2025-03-04T00:00:00.000Z" the day. */
private const val DATE_LENGTH = 10
