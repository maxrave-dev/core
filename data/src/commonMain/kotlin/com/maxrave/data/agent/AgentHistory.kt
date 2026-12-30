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

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put

/** Answers of tools older than this many requests are cut: the model has worked with them already. */
private const val WHOLE_REQUESTS = 3
private const val REQUESTS_KEPT = 30
private const val CUT_FROM = 200

internal fun message(
    role: String,
    content: String,
) = buildJsonObject {
    put("role", role)
    put("content", content)
}

internal fun toolMessage(
    id: String,
    content: String,
) = buildJsonObject {
    put("role", "tool")
    put("tool_call_id", id)
    put("content", content)
}

internal val JsonObject.role get() = (get("role") as? JsonPrimitive)?.contentOrNull

private val JsonObject.callId get() = (get("id") as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotEmpty() }

/** As it came, but for what a provider left out of it and would refuse it without: the role, and an id of its own for each call. */
internal fun JsonObject.answering(newId: () -> Long): JsonObject {
    val calls = toolCalls()
    if (role == "assistant" && calls.mapNotNullTo(HashSet()) { it.callId }.size == calls.size) return this
    val seen = HashSet<String>()
    val named = calls.map { call -> if (call.callId?.let(seen::add) == true) call else JsonObject(call + ("id" to JsonPrimitive("simpmusic_${newId()}"))) }
    val more = if (named.isEmpty()) emptyMap() else mapOf("tool_calls" to JsonArray(named))
    return JsonObject(this + ("role" to JsonPrimitive("assistant")) + more)
}

/**
 * Only what was said, up to what waits for an answer. The messages of one company hold fields another refuses, and the
 * answers of tools go with the calls they belong to.
 */
internal fun List<JsonObject>.plain(): List<JsonObject> =
    filter { it.role != "tool" && it.words().isNotEmpty() }
        .fold(emptyList<JsonObject>()) { said, next ->
            val last = said.lastOrNull()
            if (last != null && last.role == next.role) {
                said.dropLast(1) + message(next.role.orEmpty(), last.words() + "\n\n" + next.words())
            } else {
                said + message(next.role.orEmpty(), next.words())
            }
        }.dropLastWhile { it.role != "user" }

/** Nothing but what the user said last. */
internal fun List<JsonObject>.lastAsked(): List<JsonObject> = listOfNotNull(lastOrNull { it.role == "user" })

internal fun JsonObject.toolCalls(): List<JsonObject> = (get("tool_calls") as? JsonArray).orEmpty().mapNotNull { it as? JsonObject }

/** What a message says. Some providers send it in parts, and some say apart from that why they will not answer. */
internal fun JsonObject.words(): String =
    when (val content = get("content")) {
        is JsonPrimitive -> content.contentOrNull.orEmpty()
        is JsonArray -> content.mapNotNull { ((it as? JsonObject)?.get("text") as? JsonPrimitive)?.contentOrNull }.joinToString("")
        else -> ""
    }.trim().ifEmpty { (get("refusal") as? JsonPrimitive)?.contentOrNull.orEmpty().trim() }

/** With [text] from the user, in the same message as one that has no answer yet: some providers refuse two in a row. */
internal fun List<JsonObject>.hearing(text: String): List<JsonObject> {
    val open = lastOrNull()?.takeIf { it.role == "user" } ?: return this + message("user", text)
    return dropLast(1) + message("user", open.words() + "\n\n" + text)
}

/** What was stopped before the model was through says so: what the user says next goes into the same message. [answer] is for calls without one. */
internal fun List<JsonObject>.stopped(answer: String): List<JsonObject> {
    val closed = closed(answer)
    return if (closed.isEmpty() || closed.last().role == "assistant") closed else closed.hearing("$FROM_APP The user has stopped this. Leave it")
}

/** With an answer to every call: providers refuse a conversation in which one is left open. */
internal fun List<JsonObject>.closed(answer: String): List<JsonObject> {
    val asked = indexOfLast { it.role == "assistant" }.takeIf { it >= 0 } ?: return this
    val answered = drop(asked + 1).mapNotNullTo(HashSet()) { (it["tool_call_id"] as? JsonPrimitive)?.contentOrNull }
    val open = this[asked].toolCalls().mapNotNull { it.callId }.filterNot(answered::contains)
    return this + open.map { toolMessage(it, answer) }
}

/** What is sent: the requests of late, and of the older ones no long answers of tools. */
internal fun List<JsonObject>.trimmed(): List<JsonObject> {
    val requests = indices.filter { this[it].role == "user" }
    val from = requests.getOrElse(requests.size - REQUESTS_KEPT) { 0 }
    val whole = requests.getOrElse(requests.size - WHOLE_REQUESTS) { 0 }
    return mapIndexedNotNull { index, message ->
        when {
            index < from -> null
            index < whole && message.role == "tool" && message.words().length > CUT_FROM ->
                JsonObject(message + ("content" to JsonPrimitive(message.words().take(CUT_FROM) + "…")))
            else -> message
        }
    }
}
