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
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject

/** What the model of the device is asked, in one line: the Desktop app hands it to a program line by line. */
internal fun onDeviceRequest(
    messages: List<JsonObject>,
    tools: List<JsonObject>,
    /** The answer is to be a JSON object, as the messages say. */
    isJson: Boolean,
): String =
    buildJsonObject {
        put("messages", JsonArray(messages))
        if (tools.isNotEmpty()) put("tools", JsonArray(tools))
        if (isJson) putJsonObject("response_format") { put("type", "json_object") }
    }.toString()

/** The message in an answer of the model of the device. Throws an [AgentFailure] for everything that is none. */
internal fun parseOnDeviceAnswer(answer: String): JsonObject {
    val parsed = runCatching { Json.parseToJsonElement(answer) }.getOrNull() as? JsonObject
    (parsed?.get("message") as? JsonObject)?.let { return it }
    val error = parsed?.get("error") as? JsonObject
    val kind = (error?.get("kind") as? JsonPrimitive)?.contentOrNull
    val words = (error?.get("message") as? JsonPrimitive)?.contentOrNull
    // Of the others the message is a sentence for the user, which is shown with REJECTED and with nothing else.
    throw AgentFailure(if (kind == null || kind == "failed" || kind == "busy") AgentProblem.FAILED else AgentProblem.REJECTED, words)
}

/** The lines in pieces of about [letters], in their order. */
internal fun Map<String, String>.inParts(letters: Int): List<Map<String, String>> {
    val parts = mutableListOf<MutableMap<String, String>>()
    var length = 0
    for ((key, words) in this) {
        if (parts.isEmpty() || length + words.length > letters) {
            parts.add(mutableMapOf())
            length = 0
        }
        parts.last()[key] = words
        length += words.length
    }
    return parts
}
