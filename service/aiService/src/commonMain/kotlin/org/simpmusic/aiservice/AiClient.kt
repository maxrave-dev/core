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

import com.aallam.openai.api.exception.OpenAIAPIException
import com.maxrave.domain.data.model.agent.AgentFailure
import com.maxrave.domain.data.model.agent.AgentProblem
import com.maxrave.domain.data.model.metadata.Lyrics
import com.maxrave.domain.data.model.taste.TasteException
import com.maxrave.domain.data.model.taste.TasteInput
import com.maxrave.domain.data.model.taste.TasteReading
import com.maxrave.ktorext.getEngine
import io.ktor.client.HttpClient
import io.ktor.client.plugins.HttpTimeout
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonObject
import kotlin.coroutines.cancellation.CancellationException
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

class AiClient {
    private var aiService: AiService? = null
    private val chatClient =
        lazy {
            HttpClient(getEngine()) {
                install(HttpTimeout) {
                    connectTimeoutMillis = 20.seconds.inWholeMilliseconds
                    requestTimeoutMillis = 2.minutes.inWholeMilliseconds
                    socketTimeoutMillis = 2.minutes.inWholeMilliseconds
                }
            }
        }
    var host = AIHost.GEMINI
        set(value) {
            field = value
            rebuildAiService()
        }
    var apiKey: String? = null
        set(value) {
            field = value
            rebuildAiService()
        }
    var customModelId: String? = null
        set(value) {
            field = value
            rebuildAiService()
        }
    var customBaseUrl: String? = null
        set(value) {
            field = value
            rebuildAiService()
        }
    var customHeaders: Map<String, String>? = null
        set(value) {
            field = value
            rebuildAiService()
        }

    private fun rebuildAiService() {
        aiService =
            if (host == AIHost.KILO || host == AIHost.APPLE) {
                // Keyless free tier only. Picking Kilo in Settings clears the shared key and sets its model;
                // pinning both here also covers a key that comes back with a restored backup.
                // Apple's model on the device knows neither.
                AiService(aiHost = host, apiKey = "", chatClient = chatClient)
            } else if (apiKey != null) {
                AiService(
                    aiHost = host,
                    apiKey = apiKey.orEmpty(),
                    customModelId = customModelId,
                    customBaseUrl = customBaseUrl,
                    customHeaders = customHeaders,
                    chatClient = chatClient,
                )
            } else {
                null
            }
    }

    suspend fun translateLyrics(
        inputLyrics: Lyrics,
        targetLanguage: String,
    ): Result<Lyrics> =
        runCatching {
            val result =
                aiService?.translateLyrics(inputLyrics, targetLanguage)
                    ?: throw IllegalStateException("AI service is not initialized. Please set host and apiKey.")

            // Validate: check that at least some lines were actually translated
            val originalWords = inputLyrics.lines?.map { it.words } ?: emptyList()
            val translatedWords = result.lines?.map { it.words } ?: emptyList()
            val unchangedCount = originalWords.zip(translatedWords).count { (orig, trans) -> orig == trans }
            val translatableCount = originalWords.count { it.trim().isNotEmpty() && it.trim() != "♫" }

            // Reject if >80% of translatable lines are unchanged (likely same language or translation failed)
            if (translatableCount > 0 && unchangedCount.toFloat() / translatableCount > 0.8f) {
                throw IllegalStateException("Translation failed or returned empty lyrics or same language.")
            }

            result
        }

    /** The model's next message in a conversation with [tools], see [AiService.chat]. A failure is an [AgentFailure]. */
    suspend fun chat(
        messages: List<JsonObject>,
        tools: List<JsonObject>,
    ): Result<JsonObject> {
        val service = aiService ?: return Result.failure(AgentFailure(AgentProblem.NOT_CONFIGURED))
        return try {
            Result.success(service.chat(messages, tools))
        } catch (e: CancellationException) {
            throw e
        } catch (e: AgentFailure) {
            Result.failure(e)
        } catch (e: TasteException) {
            // What the service says when the provider has no model of its own and none was set.
            Result.failure(AgentFailure(AgentProblem.NOT_CONFIGURED, cause = e))
        } catch (e: Exception) {
            Result.failure(AgentFailure(AgentProblem.FAILED, e.message, e))
        }
    }

    /** The provider's model IDs for the picker in Settings; a failure means the ID is typed by hand. */
    suspend fun listModels(): Result<List<String>> {
        val service = aiService ?: return Result.failure(IllegalStateException("AI service is not initialized. Please set host and apiKey."))
        return try {
            // The client only bounds socket reads (2 min) and nothing else, so a request that never
            // connects kept the picker loading for good. withTimeoutOrNull, not withTimeout: its
            // TimeoutCancellationException is a CancellationException and would be rethrown below.
            withTimeoutOrNull(MODEL_LIST_TIMEOUT) { service.listModels() }
                ?.let { Result.success(it) }
                ?: Result.failure(IllegalStateException("No model list within $MODEL_LIST_TIMEOUT"))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    /**
     * A reading of the listener's taste.
     *
     * Every failure comes back as a [TasteException] sorted by what the user can do about it: a
     * refused key or model is fixed in Settings, everything else is worth another try. The layers
     * above never see this library's own exception types.
     */
    suspend fun describeTaste(input: TasteInput): Result<TasteReading> {
        // The taste prompt carries listening history, and Kilo's keyless free tier may route to
        // providers that log prompts (kilo.ai/docs), so it only ever goes out under the user's own key.
        // The model of the device sends nothing anywhere.
        if (host != AIHost.APPLE && (apiKey.isNullOrEmpty() || host == AIHost.KILO)) return Result.failure(TasteException(TasteException.Kind.NOT_CONFIGURED))
        val service = aiService ?: return Result.failure(TasteException(TasteException.Kind.NOT_CONFIGURED))
        return try {
            Result.success(service.describeTaste(input))
        } catch (e: CancellationException) {
            throw e
        } catch (e: TasteException) {
            Result.failure(e)
        } catch (e: AgentFailure) {
            val kind =
                when (e.problem) {
                    AgentProblem.NOT_CONFIGURED -> TasteException.Kind.NOT_CONFIGURED
                    AgentProblem.REJECTED -> TasteException.Kind.REJECTED
                    else -> TasteException.Kind.TEMPORARY
                }
            Result.failure(TasteException(kind, message = e.message, cause = e))
        } catch (e: OpenAIAPIException) {
            val kind = if (e.statusCode in REJECTED_STATUS) TasteException.Kind.REJECTED else TasteException.Kind.TEMPORARY
            Result.failure(TasteException(kind, e.statusCode, e.error.detail?.message ?: e.message, e))
        } catch (e: Exception) {
            Result.failure(TasteException(TasteException.Kind.TEMPORARY, message = e.message, cause = e))
        }
    }

    private companion object {
        /** Bad request, bad key, no access, unknown model: retrying cannot help, Settings can. */
        val REJECTED_STATUS = setOf(400, 401, 403, 404)

        /** Past this the picker gives up on the list and asks for the ID to be typed. */
        val MODEL_LIST_TIMEOUT = 15.seconds
    }
}