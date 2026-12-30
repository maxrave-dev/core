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

package com.maxrave.data.aitools

import com.maxrave.domain.data.model.aitools.AiTool
import com.maxrave.domain.data.model.aitools.AiToolAccess
import com.maxrave.domain.data.model.browse.album.Track
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

internal const val IDS_FROM = "Ids come from the answers of the other tools"

/** A song as every tool tells it. */
internal fun Track.toJson(more: JsonObjectBuilder.() -> Unit = {}): JsonObject =
    songJson(videoId, title, artists.orEmpty().map { it.name }, album?.name, durationSeconds, isExplicit, more)

internal fun songJson(
    videoId: String,
    title: String,
    artists: List<String>,
    album: String?,
    seconds: Int?,
    isExplicit: Boolean,
    more: JsonObjectBuilder.() -> Unit = {},
): JsonObject =
    buildJsonObject {
        put("id", AiItemId(AiItemId.Kind.SONG, videoId).toString())
        put("title", title)
        put("artists", texts(artists.filter { it.isNotBlank() }))
        if (!album.isNullOrBlank()) put("album", album)
        if (seconds != null && seconds > 0) put("seconds", seconds)
        if (isExplicit) put("explicit", true)
        more()
    }

/** An album, a playlist, an artist or a podcast, to be opened, played or saved by its id. */
internal fun itemJson(
    kind: AiItemId.Kind,
    value: String,
    title: String,
    by: String? = null,
    more: JsonObjectBuilder.() -> Unit = {},
): JsonObject =
    buildJsonObject {
        put("id", AiItemId(kind, value.removePrefix("VL")).toString())
        put(if (kind == AiItemId.Kind.ARTIST) "name" else "title", title)
        if (!by.isNullOrBlank()) put("by", by)
        more()
    }

internal fun texts(values: List<String>) = JsonArray(values.map(::JsonPrimitive))

internal fun itemsJson(
    items: List<JsonObject>,
    more: Boolean,
    head: JsonObjectBuilder.() -> Unit = {},
): JsonObject =
    buildJsonObject {
        head()
        put("items", JsonArray(items))
        if (more) put("more", true)
    }

/** What an AI reads about a tool. [takes] is the JSON schema of each argument. */
internal fun aiTool(
    name: String,
    title: String,
    description: String,
    access: AiToolAccess,
    readOnly: Boolean,
    takes: Map<String, JsonObject>,
    required: List<String> = emptyList(),
    destructive: Boolean = false,
) = AiTool(
    name = name,
    title = title,
    description = description,
    input =
        buildJsonObject {
            put("type", "object")
            put("properties", JsonObject(takes))
            if (required.isNotEmpty()) put("required", texts(required))
            put("additionalProperties", false)
        },
    access = access,
    readOnly = readOnly,
    destructive = destructive,
)

internal fun takesText(description: String) = taking("string", description)

internal fun takesFlag(description: String) = taking("boolean", description)

internal fun takesWhole(range: IntRange, description: String) =
    taking("integer", description) {
        put("minimum", range.first)
        put("maximum", range.last)
    }

internal fun takesDecimal(range: ClosedFloatingPointRange<Double>, description: String) =
    taking("number", description) {
        put("minimum", range.start)
        put("maximum", range.endInclusive)
    }

internal fun takesDecimals(count: Int, range: ClosedFloatingPointRange<Double>, description: String) =
    taking("array", description) {
        put(
            "items",
            buildJsonObject {
                put("type", "number")
                put("minimum", range.start)
                put("maximum", range.endInclusive)
            },
        )
        put("minItems", count)
        put("maxItems", count)
    }

/** Of what a tool answers, the part that says what it cannot tell. */
internal const val NOT_KNOWN = "not_known_here"

internal fun takesWord(words: List<String>, description: String) = taking("string", description) { put("enum", texts(words)) }

internal fun takesTexts(max: Int, description: String) =
    taking("array", description) {
        put("items", buildJsonObject { put("type", "string") })
        put("minItems", 1)
        put("maxItems", max)
    }

internal fun takesWanted(max: Int, description: String) =
    taking("array", description) {
        put(
            "items",
            buildJsonObject {
                put("type", "object")
                put("properties", JsonObject(mapOf("title" to takesText("The song's title"), "artist" to takesText("Who it is by"))))
                put("required", texts(listOf("title", "artist")))
                put("additionalProperties", false)
            },
        )
        put("minItems", 1)
        put("maxItems", max)
    }

/** One of several [shapes], as the description says. Some providers refuse an argument that tells no type at all. */
internal fun takesAny(description: String, vararg shapes: JsonObject) =
    buildJsonObject {
        put("description", description)
        put("anyOf", JsonArray(shapes.toList()))
    }

internal fun shape(type: String, more: JsonObjectBuilder.() -> Unit = {}) =
    buildJsonObject {
        put("type", type)
        more()
    }

private fun taking(type: String, description: String, more: JsonObjectBuilder.() -> Unit = {}) =
    buildJsonObject {
        put("type", type)
        put("description", description)
        more()
    }
