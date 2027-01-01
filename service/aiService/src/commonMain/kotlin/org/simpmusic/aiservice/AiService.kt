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

import com.aallam.openai.api.chat.ChatCompletion
import com.aallam.openai.api.chat.ChatResponseFormat
import com.aallam.openai.api.chat.JsonSchema
import com.aallam.openai.api.chat.chatCompletionRequest
import com.aallam.openai.api.http.Timeout
import com.aallam.openai.api.model.ModelId
import com.aallam.openai.client.OpenAI
import com.aallam.openai.client.OpenAIConfig
import com.aallam.openai.client.OpenAIHost
import com.maxrave.domain.data.model.agent.AgentFailure
import com.maxrave.domain.data.model.agent.AgentProblem
import com.maxrave.domain.data.model.metadata.Line
import com.maxrave.domain.data.model.metadata.Lyrics
import com.maxrave.domain.data.model.taste.TasteException
import com.maxrave.domain.data.model.taste.TasteInput
import com.maxrave.domain.data.model.taste.TasteReading
import com.maxrave.domain.manager.DataStoreManager
import com.maxrave.domain.manager.OnDeviceAi
import com.maxrave.ktorext.getEngine
import io.ktor.client.HttpClient
import io.ktor.client.plugins.api.Send
import io.ktor.client.plugins.api.createClientPlugin
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.parameter
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.contentType
import io.ktor.http.isSuccess
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import kotlin.coroutines.cancellation.CancellationException
import kotlin.time.Duration.Companion.minutes

class AiService(
    private val aiHost: AIHost = AIHost.GEMINI,
    private val apiKey: String,
    private val customModelId: String? = null,
    private val customBaseUrl: String? = null,
    private val customHeaders: Map<String, String>? = null,
    /** For [chat]. It outlives this service, which is made anew with every change of the settings. */
    private val chatClient: Lazy<HttpClient>,
) {
    private val json =
        Json {
            ignoreUnknownKeys = true
            isLenient = true
            explicitNulls = false
        }
    private val openAI: OpenAI by lazy {
        val presetHost = aiHost.presetHost
        if (presetHost != null && apiKey.isEmpty()) {
            // Only Kilo gets here (AiClient builds no service without a key otherwise). Its free
            // models take anonymous calls, i.e. no Authorization header at all, while the library
            // always sends "Bearer <token>" and Kilo refuses an empty one as invalid_token.
            OpenAI(
                OpenAIConfig(
                    token = apiKey,
                    timeout = REQUEST_TIMEOUT,
                    host = presetHost,
                    engine = getEngine().create(),
                    httpClientConfig = { install(DropEmptyBearer) },
                ),
            )
        } else if (presetHost != null) {
            OpenAI(OpenAIConfig(token = apiKey, timeout = REQUEST_TIMEOUT, host = presetHost, engine = getEngine().create()))
        } else {
            val baseUrl = customBaseUrl ?: "https://api.openai.com/v1/"
            val config =
                OpenAIConfig(
                    token = apiKey,
                    timeout = REQUEST_TIMEOUT,
                    host = OpenAIHost(baseUrl = baseUrl),
                    headers = customHeaders ?: emptyMap(),
                    engine = getEngine().create(),
                )
            OpenAI(config)
        }
    }

    // A preset provider has no default model: Settings marks its model ID as required, and a
    // request without one is reported as setup the user still has to finish.
    private val model by lazy {
        if (!customModelId.isNullOrEmpty()) {
            ModelId(customModelId)
        } else {
            when (aiHost) {
                AIHost.GEMINI -> ModelId("gemini-3.6-flash")
                AIHost.OPENAI, AIHost.CUSTOM_OPENAI -> ModelId("gpt-4o")
                AIHost.KILO -> ModelId(DataStoreManager.AI_KILO_MODEL)
                else -> throw TasteException(TasteException.Kind.NOT_CONFIGURED, message = "No model ID set for ${aiHost.name}")
            }
        }
    }

    /**
     * The provider's model IDs, sorted, from its OpenAI-style `GET /models` (Anthropic: its own List
     * Models API, [anthropicModels]). Throws when the provider
     * has no such endpoint or answers in another shape; Settings then asks for the ID by hand.
     * Gemini names its models `models/gemini-…` while requests use the bare ID, so the prefix goes.
     */
    suspend fun listModels(): List<String> =
        when (aiHost) {
            AIHost.ANTHROPIC -> anthropicModels()
            AIHost.APPLE -> emptyList()
            else -> openAI.models().map { if (aiHost == AIHost.GEMINI) it.id.id.removePrefix("models/") else it.id.id }
        }.distinct().sorted()

    /**
     * Anthropic documents no OpenAI-style `/models`: its own List Models API takes the key as
     * `x-api-key` with an `anthropic-version`, and answers `data[].id`. `limit` goes up to 1000, so
     * one page holds every model.
     */
    private suspend fun anthropicModels(): List<String> {
        val client = HttpClient(getEngine())
        try {
            val response =
                client.get("https://api.anthropic.com/v1/models") {
                    parameter("limit", 1000)
                    header("x-api-key", apiKey)
                    header("anthropic-version", ANTHROPIC_VERSION)
                }
            check(response.status.isSuccess()) { "Anthropic model list: HTTP ${response.status.value}" }
            return json
                .parseToJsonElement(response.bodyAsText())
                .jsonObject["data"]
                ?.jsonArray
                .orEmpty()
                .mapNotNull { it.jsonObject["id"]?.jsonPrimitive?.contentOrNull }
        } finally {
            client.close()
        }
    }

    /**
     * One reading of the listener's taste from [input].
     *
     * Sent without a `responseFormat`, unlike [translateLyrics]: providers reached through the
     * custom OpenAI-compatible path do not all accept `json_schema` (issue #2297 traced DeepSeek's
     * chat endpoint to `json_object` only), and a refused format fails the whole request. The
     * prompt asks for a bare JSON object instead, and [parseTasteReading] reads it leniently.
     */
    suspend fun describeTaste(input: TasteInput): TasteReading {
        if (aiHost == AIHost.APPLE) return readTaste(askDevice(TASTE_SYSTEM_PROMPT, input.toPromptData()))
        val request =
            chatCompletionRequest {
                this.model = this@AiService.model
                messages {
                    system {
                        content = TASTE_SYSTEM_PROMPT
                    }
                    user {
                        content {
                            text(input.toPromptData())
                        }
                    }
                }
            }
        val raw =
            openAI
                .chatCompletion(request)
                .choices
                .firstOrNull()
                ?.message
                ?.content
                ?: throw TasteException(TasteException.Kind.TEMPORARY, message = "Empty response from AI")
        return readTaste(raw)
    }

    private fun readTaste(raw: String): TasteReading =
        parseTasteReading(raw)
            ?: throw TasteException(TasteException.Kind.TEMPORARY, message = "Unreadable response from AI")

    /** The words with which the model of the device answers [prompt], in JSON as the prompt has to say. */
    private suspend fun askDevice(
        system: String,
        prompt: String,
    ): String {
        val messages =
            listOf("system" to system, "user" to prompt).map { (role, content) ->
                buildJsonObject {
                    put("role", role)
                    put("content", content)
                }
            }
        return (askDevice(messages, isJson = true)["content"] as? JsonPrimitive)?.contentOrNull.orEmpty()
    }

    private suspend fun askDevice(
        messages: List<JsonObject>,
        tools: List<JsonObject> = emptyList(),
        isJson: Boolean = false,
    ): JsonObject {
        val model = OnDeviceAi.model ?: throw AgentFailure(AgentProblem.NOT_CONFIGURED)
        val answer = withTimeoutOrNull(ON_DEVICE_TIMEOUT) { model.answer(onDeviceRequest(messages, tools, isJson)) }
        return parseOnDeviceAnswer(answer ?: throw AgentFailure(AgentProblem.FAILED))
    }

    /**
     * The model's next message in a conversation with [tools], raw as it came.
     *
     * Not through the library: its ToolCall keeps an id and a function, and drops whatever else a provider puts there.
     * Gemini 3 and later refuse the next request without the signature they gave with a call, and others send their
     * reasoning along in fields of their own. So the caller puts this very object into [messages] of the next request.
     */
    suspend fun chat(
        messages: List<JsonObject>,
        tools: List<JsonObject>,
    ): JsonObject {
        if (aiHost == AIHost.APPLE) return askDevice(messages, tools)
        val host = aiHost.presetHost ?: OpenAIHost(baseUrl = customBaseUrl ?: "https://api.openai.com/v1/")
        val body =
            buildJsonObject {
                put("model", model.id)
                put("messages", JsonArray(messages))
                if (tools.isNotEmpty()) put("tools", JsonArray(tools))
            }
        val response =
            try {
                chatClient.value.post(host.baseUrl.trimEnd('/') + "/chat/completions") {
                    host.queryParams.forEach { (name, value) -> parameter(name, value) }
                    if (apiKey.isNotEmpty()) header(HttpHeaders.Authorization, "Bearer $apiKey")
                    if (aiHost.presetHost == null) customHeaders?.forEach { (name, value) -> header(name, value) }
                    contentType(ContentType.Application.Json)
                    setBody(body.toString())
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                throw AgentFailure(AgentProblem.NO_CONNECTION, cause = error)
            }
        val text =
            try {
                response.bodyAsText()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                throw AgentFailure(AgentProblem.NO_CONNECTION, cause = error)
            }
        return parseChatAnswer(response.status.value, text)
    }

    suspend fun translateLyrics(
        inputLyrics: Lyrics,
        targetLanguage: String,
    ): Lyrics {
        val lines = inputLyrics.lines ?: throw IllegalStateException("No lyrics lines to translate")

        // Build key-value map: index -> words (only non-empty lines)
        val indexToWords = mutableMapOf<String, String>()
        lines.forEachIndexed { index, line ->
            val words = line.words.trim()
            if (words.isNotEmpty() && words != "♫") {
                indexToWords[index.toString()] = words
            }
        }

        if (indexToWords.isEmpty()) {
            throw IllegalStateException("No translatable lyrics lines found")
        }

        // The model of the device holds a few thousand tokens at a time, what it answers included.
        val parts = if (aiHost == AIHost.APPLE) indexToWords.inParts(ON_DEVICE_LETTERS) else listOf(indexToWords)
        val translatedMap = parts.fold(emptyMap<String, String>()) { done, part -> done + translate(part, targetLanguage) }
        if (translatedMap.isEmpty()) {
            throw IllegalStateException(
                "Input lyrics are already in the target language ($targetLanguage). Translation aborted.",
            )
        }

        // Map translated text back to original lines, preserving all timestamps
        val translatedLines = lines.mapIndexed { index, originalLine ->
            val translatedWords = translatedMap[index.toString()]
            if (translatedWords != null) {
                Line(
                    startTimeMs = originalLine.startTimeMs,
                    endTimeMs = originalLine.endTimeMs,
                    words = translatedWords,
                    syllables = null,
                )
            } else {
                // Non-translatable line (empty or ♫): keep original
                Line(
                    startTimeMs = originalLine.startTimeMs,
                    endTimeMs = originalLine.endTimeMs,
                    words = originalLine.words,
                    syllables = originalLine.syllables,
                )
            }
        }

        return Lyrics(
            error = false,
            lines = translatedLines,
            syncType = inputLyrics.syncType,
        )
    }

    /** The [indexToWords] that are translated, none when they are in the language already. */
    private suspend fun translate(
        indexToWords: Map<String, String>,
        targetLanguage: String,
    ): Map<String, String> {
        val inputJson = json.encodeToString(MapSerializer(String.serializer(), String.serializer()), indexToWords)

        val instructions =
            "You are a song lyrics translation assistant.\n" +
            "\n" +
            "TASK:\n" +
            "- You will receive a JSON object where keys are line indices and values are lyrics text.\n" +
            "- FIRST, detect the dominant language of the input lyrics.\n" +
            "- If the detected language is the SAME as the target language code, return an EMPTY \"translations\" object. Do NOT translate. Do NOT paraphrase.\n" +
            "- Otherwise, translate ONLY the values to the target language.\n" +
            "- When translating: keep ALL keys exactly the same, output MUST have the EXACT same number of entries as the input, do NOT merge/split/add/remove any entries, and preserve the song's meaning, tone, and emotion.\n" +
            "\n" +
            "OUTPUT:\n" +
            translationOutputInstructions
        val language = "Target language: $targetLanguage"
        val input = "Input lyrics: $inputJson"
        val jsonContent =
            if (aiHost == AIHost.APPLE) {
                askDevice(instructions, "$language\n$input")
            } else {
                askForTranslation(instructions, language, input)
            }
        val jsonData =
            Regex(
                "```json\\s*([\\s\\S]*?)```",
            ).find(jsonContent)
                ?.groups
                ?.firstOrNull()
                ?.value ?: jsonContent
        val cleanedJson = jsonData.replace("```json", "").replace("```", "")
        return parseTranslations(cleanedJson)
    }

    private suspend fun askForTranslation(
        instructions: String,
        language: String,
        input: String,
    ): String {
        val request =
            chatCompletionRequest {
                this.model = this@AiService.model
                responseFormat = translationFormat
                messages {
                    system {
                        content = instructions
                    }
                    user {
                        content {
                            text(language)
                        }
                        content {
                            text(input)
                        }
                    }
                }
            }
        val completion: ChatCompletion = openAI.chatCompletion(request)
        return completion.choices
            .firstOrNull()
            ?.message
            ?.content ?: throw IllegalStateException("No response from AI")
    }

    /**
     * The output format each provider accepts, per its own documentation (checked 2026-11-23), so
     * the reply is always JSON that [parseTranslations] can read. Anthropic's OpenAI layer takes only
     * `json_schema` with `strict: true`, and strict schemas cannot have open keys, so it gets the
     * key/value list. DeepSeek takes only `json_object`; Groq, Mistral, xAI, Fireworks, Cerebras
     * and OpenRouter document it for every model, while `json_schema` is per model on most of
     * them. Together documents `json_schema` only; the custom endpoint keeps the format it had.
     * Kilo takes `json_object`, and refuses the open `json_schema` (no `properties`) with a 400.
     */
    private val translationFormat: ChatResponseFormat
        get() =
            when (aiHost) {
                AIHost.GEMINI, AIHost.OPENAI, AIHost.CUSTOM_OPENAI, AIHost.TOGETHER -> {
                    ChatResponseFormat.jsonSchema(aiResponseJsonSchema)
                }

                AIHost.ANTHROPIC -> {
                    ChatResponseFormat.jsonSchema(strictResponseJsonSchema)
                }

                AIHost.DEEPSEEK, AIHost.GROQ, AIHost.MISTRAL, AIHost.XAI, AIHost.FIREWORKS,
                AIHost.CEREBRAS, AIHost.OPENROUTER, AIHost.KILO, AIHost.APPLE,
                -> {
                    ChatResponseFormat.JsonObject
                }
            }

    /**
     * The OUTPUT part of the translation prompt, matching [translationFormat]. DeepSeek's JSON mode
     * asks for an example of the reply in the prompt, Together asks for the schema itself in the
     * system prompt, and the strict schema returns a list rather than a map, so its prompt says so.
     */
    private val translationOutputInstructions: String
        get() =
            when (aiHost) {
                AIHost.ANTHROPIC -> {
                    "- A JSON object whose \"translations\" field is a list of {\"key\": line index, \"value\": translated text} " +
                        "pairs, one per input entry (or an empty list when the input is already in the target language).\n" +
                        "- Example: {\"translations\": [{\"key\": \"0\", \"value\": \"First line\"}, {\"key\": \"2\", \"value\": \"Third line\"}]}"
                }

                else -> {
                    "- A JSON object with the \"translations\" field containing the same keys mapped to translated values " +
                        "(or an empty object when the input is already in the target language).\n" +
                        "- Example: {\"translations\": {\"0\": \"First line\", \"2\": \"Third line\"}}" +
                        if (aiHost == AIHost.TOGETHER) "\n- JSON Schema of the reply: $translationJsonSchema" else ""
                }
            }

    /**
     * The `translations` of a reply as line index → text: an object of them (the open schema and
     * `json_object`), or the list of key/value pairs the strict schema asks for.
     */
    private fun parseTranslations(raw: String): Map<String, String> =
        when (val translations = (json.parseToJsonElement(raw) as? JsonObject)?.get("translations")) {
            is JsonObject -> {
                translations.mapNotNull { (key, value) -> (value as? JsonPrimitive)?.content?.let { key to it } }.toMap()
            }

            is JsonArray -> {
                translations
                    .mapNotNull { item ->
                        val pair = item as? JsonObject ?: return@mapNotNull null
                        val key = (pair["key"] as? JsonPrimitive)?.content ?: return@mapNotNull null
                        val value = (pair["value"] as? JsonPrimitive)?.content ?: return@mapNotNull null
                        key to value
                    }.toMap()
            }

            else -> {
                emptyMap()
            }
        }

    companion object {
        /**
         * How long a request may go without a byte coming back. The library's default is 30 s,
         * which a model that thinks before answering — or a router in front of one — exceeds on an
         * open-ended prompt like the taste reading, and the request then dies with
         * "Socket timeout has expired" while the provider is still working on it.
         */
        private val REQUEST_TIMEOUT = Timeout(socket = 2.minutes)

        private const val ANTHROPIC_VERSION = "2023-06-01"

        private val ON_DEVICE_TIMEOUT = 2.minutes

        /** Of lyrics at a time: in some languages the translation takes a token for every letter. */
        private const val ON_DEVICE_LETTERS = 1_200

        private val translationJsonSchema: JsonObject =
            buildJsonObject {
                put("type", "object")
                putJsonObject("properties") {
                    putJsonObject("translations") {
                        put("type", "object")
                        putJsonObject("additionalProperties") {
                            put("type", "string")
                        }
                    }
                }
                putJsonArray("required") {
                    add("translations")
                }
            }
        private val aiResponseJsonSchema =
            JsonSchema(
                name = "ai_translation_schema",
                schema = translationJsonSchema,
                strict = false,
            )

        /** The same reply for a strict schema: every object closed, so the open map becomes a list. */
        private val strictResponseJsonSchema =
            JsonSchema(
                name = "ai_translation_schema",
                schema =
                    buildJsonObject {
                        put("type", "object")
                        putJsonObject("properties") {
                            putJsonObject("translations") {
                                put("type", "array")
                                putJsonObject("items") {
                                    put("type", "object")
                                    putJsonObject("properties") {
                                        putJsonObject("key") { put("type", "string") }
                                        putJsonObject("value") { put("type", "string") }
                                    }
                                    putJsonArray("required") {
                                        add("key")
                                        add("value")
                                    }
                                    put("additionalProperties", false)
                                }
                            }
                        }
                        putJsonArray("required") { add("translations") }
                        put("additionalProperties", false)
                    },
                strict = true,
            )
    }
}

/**
 * The AI provider. The stored setting is the entry's name in lower case ("gemini", "custom_openai",
 * "openrouter"…), so a new entry needs no mapping of its own. [presetHost] is the library's preset
 * for that provider; [CUSTOM_OPENAI] takes the base URL and headers from Settings instead.
 */
enum class AIHost(
    internal val presetHost: OpenAIHost?,
) {
    GEMINI(OpenAIHost.Gemini),
    OPENAI(OpenAIHost.OpenAI),
    CUSTOM_OPENAI(null),
    OPENROUTER(OpenAIHost.OpenRouter),
    GROQ(OpenAIHost.Groq),
    DEEPSEEK(OpenAIHost.DeepSeek),
    MISTRAL(OpenAIHost.Mistral),
    XAI(OpenAIHost.XAI),
    TOGETHER(OpenAIHost.Together),
    FIREWORKS(OpenAIHost.Fireworks),
    CEREBRAS(OpenAIHost.Cerebras),
    ANTHROPIC(OpenAIHost.Anthropic),

    /** Works with no key: free models only, 200 requests an hour per IP (kilo.ai/docs/gateway/authentication). */
    KILO(OpenAIHost(baseUrl = "https://ai-gateway.kilo.ai/api/v1/")),

    /** Apple's model on the device itself, no host at all: see [OnDeviceAi]. */
    APPLE(null),
    ;

    companion object {
        /** The entry a stored provider setting names; Gemini when it names none. */
        fun fromSetting(provider: String): AIHost = entries.firstOrNull { it.name.equals(provider, ignoreCase = true) } ?: GEMINI
    }
}

/**
 * Removes the `Authorization: Bearer ` the library's Auth plugin adds for an empty token, so the
 * call goes out anonymous. Auth adds it while building the request; this runs later, at send.
 */
private val DropEmptyBearer =
    createClientPlugin("DropEmptyBearer") {
        on(Send) { request ->
            if (request.headers[HttpHeaders.Authorization]?.removePrefix("Bearer")?.isBlank() == true) {
                request.headers.remove(HttpHeaders.Authorization)
            }
            proceed(request)
        }
    }