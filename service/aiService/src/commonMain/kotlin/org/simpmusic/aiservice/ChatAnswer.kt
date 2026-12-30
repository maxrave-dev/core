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
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

private const val LONGEST_MESSAGE = 200

/** The message in the answer of `chat/completions`. Throws an [AgentFailure] for everything that is none. */
internal fun parseChatAnswer(
    status: Int,
    body: String,
): JsonObject {
    // Gemini wraps an error in a list.
    val parsed = runCatching { Json.parseToJsonElement(body) }.getOrNull().let { (it as? JsonArray)?.firstOrNull() ?: it } as? JsonObject
    val choice = (parsed?.get("choices") as? JsonArray)?.firstOrNull() as? JsonObject
    val error = listOf(parsed?.get("error"), choice?.get("error")).firstOrNull { it != null && it !is JsonNull }
    if (status !in 200..299) throw AgentFailure(problemOf(status), error.toWords())
    // A router can answer 200 and put what went wrong behind it into the body, beside what had come of the answer by then.
    val message = (choice?.get("message") as? JsonObject).takeIf { error == null }
        ?: throw AgentFailure(problemOf(((error as? JsonObject)?.get("code") as? JsonPrimitive)?.contentOrNull?.toIntOrNull() ?: 500), error.toWords())
    return message
}

private fun problemOf(status: Int): AgentProblem =
    when (status) {
        400, 401, 403, 404, 422 -> AgentProblem.REJECTED
        402, 429 -> AgentProblem.LIMIT
        else -> AgentProblem.FAILED
    }

private fun JsonElement?.toWords(): String? {
    val said = (this as? JsonObject)?.get("message") ?: this
    return (said as? JsonPrimitive)?.contentOrNull?.trim()?.takeIf { it.isNotEmpty() }?.take(LONGEST_MESSAGE)
}
