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

package org.simpmusic.listenbrainz

import com.maxrave.ktorext.getEngine
import com.maxrave.ktorext.lanHttpEngine
import com.maxrave.ktorext.network.isLocalHost
import com.maxrave.logger.Logger
import io.ktor.client.HttpClient
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsText
import io.ktor.content.TextContent
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.Url
import io.ktor.http.isSuccess
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import kotlin.coroutines.cancellation.CancellationException

// ListenBrainz needs no app key or secret: each user pastes their own token from
// listenbrainz.org/settings, so this module ships in the FOSS build too (unlike `lastfm`).
// API: https://listenbrainz.readthedocs.io/en/latest/users/api/core.html

private const val TAG = "ListenBrainz"
/** listenbrainz.org's own API. A self-hosted server that speaks the same API can be used instead. */
const val OFFICIAL_API_BASE = "https://api.listenbrainz.org/1/"
private const val CLIENT_NAME = "SimpMusic"

/** What a listen says about a track, in the shape of ListenBrainz's `track_metadata`. */
data class ListenBrainzTrack(
    val artist: String,
    val track: String,
    val album: String? = null,
    val durationSeconds: Int? = null,
    val videoId: String? = null,
)

/** Answer to [validateToken]. [Failed] means the check itself did not complete (network, server). */
sealed interface ListenBrainzTokenCheck {
    data class Valid(
        val username: String,
    ) : ListenBrainzTokenCheck

    data object Invalid : ListenBrainzTokenCheck

    data class Failed(
        val message: String,
    ) : ListenBrainzTokenCheck
}

/** Outcome of a submit. [InvalidToken] (HTTP 401) is the one worth acting on: the user reset the token. */
sealed interface ListenBrainzOutcome {
    data object Ok : ListenBrainzOutcome

    data object InvalidToken : ListenBrainzOutcome

    /** [retryable] when the listen never got a real answer: no network, a rate limit (429) or a 5xx. */
    data class Error(
        val message: String,
        val retryable: Boolean = false,
    ) : ListenBrainzOutcome

    /** HTTP 413: the body is over the server's limit (multi-scrobbler defaults to 100 KB). */
    data object TooLarge : ListenBrainzOutcome
}

/**
 * The API base the user typed, cleaned up: trimmed, with a trailing slash. Null when it is not an
 * http(s) URL, or when it is plain http to a host outside the user's own network: the token rides
 * in every request, so it only goes out unencrypted to a server at home.
 * Only the standard layout is supported: `<base>validate-token` and `<base>submit-listens`.
 */
fun normalizeApiBase(input: String): String? {
    val trimmed = input.trim()
    if (trimmed.isEmpty()) return OFFICIAL_API_BASE
    val url = runCatching { Url(trimmed) }.getOrNull() ?: return null
    if (url.host.isEmpty()) return null
    val scheme = url.protocol.name
    if (scheme != "https" && !(scheme == "http" && isLocalHost(url.host))) return null
    if (!trimmed.startsWith("$scheme://", ignoreCase = true)) return null
    return if (trimmed.endsWith("/")) trimmed else "$trimmed/"
}

private val json = Json { ignoreUnknownKeys = true }

// Credentials ride in every request, so neither client follows a redirect: a server must not be
// able to send the token on to another host.
private val client = listenBrainzClient(HttpClient(getEngine()))
private val lanClient = listenBrainzClient(HttpClient(lanHttpEngine()))

private fun listenBrainzClient(base: HttpClient): HttpClient =
    base.config {
        followRedirects = false
        install(HttpTimeout) {
            connectTimeoutMillis = 15_000
            requestTimeoutMillis = 15_000
            socketTimeoutMillis = 15_000
        }
    }

/** Plain http only ever reaches a local host ([normalizeApiBase]); iOS needs [lanHttpEngine] for it. */
private fun clientFor(apiBase: String): HttpClient = if (apiBase.startsWith("http://")) lanClient else client

/** Checks a pasted token. `GET /1/validate-token` answers 200 either way and says so in `valid`. */
suspend fun validateToken(
    token: String,
    apiBase: String = OFFICIAL_API_BASE,
): ListenBrainzTokenCheck =
    try {
        val response =
            clientFor(apiBase).get(apiBase + "validate-token") {
                header(HttpHeaders.Authorization, "Token ${token.trim()}")
            }
        val body = response.bodyAsText()
        if (!response.status.isSuccess()) {
            ListenBrainzTokenCheck.Failed("HTTP ${response.status.value}")
        } else {
            val answer = json.parseToJsonElement(body).jsonObject
            val valid = answer["valid"]?.jsonPrimitive?.booleanOrNull == true
            val username = answer["user_name"]?.jsonPrimitive?.contentOrNull
            if (valid && !username.isNullOrEmpty()) {
                ListenBrainzTokenCheck.Valid(username)
            } else {
                ListenBrainzTokenCheck.Invalid
            }
        }
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Logger.w(TAG, "validate-token failed: ${e.message}")
        ListenBrainzTokenCheck.Failed(e.message ?: e::class.simpleName.orEmpty())
    }

/** Tells ListenBrainz what is playing now. Shown on the profile, never stored as a listen. */
suspend fun submitPlayingNow(
    token: String,
    track: ListenBrainzTrack,
    apiBase: String = OFFICIAL_API_BASE,
): ListenBrainzOutcome = submit(token, apiBase, listenPayload(track, listenedAtEpochSeconds = null))

/** Records a listen. [listenedAtEpochSeconds] is when playback started. */
suspend fun submitListen(
    token: String,
    track: ListenBrainzTrack,
    listenedAtEpochSeconds: Long,
    apiBase: String = OFFICIAL_API_BASE,
): ListenBrainzOutcome = submit(token, apiBase, listenPayload(track, listenedAtEpochSeconds))

/** Listens this many to a request at most; ListenBrainz's own limit is 1000. */
const val MAX_IMPORT_BATCH = 500

/**
 * Sends listens that could not be sent when they happened, as one `import` submission. Listens with
 * a blank artist or track name are left out, as [submitListen] leaves them out.
 */
suspend fun submitImport(
    token: String,
    listens: List<Pair<ListenBrainzTrack, Long>>,
    apiBase: String = OFFICIAL_API_BASE,
): ListenBrainzOutcome = submit(token, apiBase, importPayload(listens))

private suspend fun submit(
    token: String,
    apiBase: String,
    payload: JsonObject?,
): ListenBrainzOutcome {
    // ListenBrainz rejects a listen without both names (HTTP 400), so it is not worth sending.
    payload ?: return ListenBrainzOutcome.Error("Missing artist or track name")
    return try {
        val response: HttpResponse =
            clientFor(apiBase).post(apiBase + "submit-listens") {
                header(HttpHeaders.Authorization, "Token ${token.trim()}")
                setBody(TextContent(payload.toString(), ContentType.Application.Json))
            }
        when {
            response.status.isSuccess() -> ListenBrainzOutcome.Ok
            response.status == HttpStatusCode.Unauthorized -> ListenBrainzOutcome.InvalidToken
            response.status == HttpStatusCode.PayloadTooLarge -> ListenBrainzOutcome.TooLarge
            else ->
                ListenBrainzOutcome.Error(
                    message = "HTTP ${response.status.value}: ${response.bodyAsText().take(200)}",
                    retryable = response.status == HttpStatusCode.TooManyRequests || response.status.value >= 500,
                )
        }
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        ListenBrainzOutcome.Error(e.message ?: e::class.simpleName.orEmpty(), retryable = true)
    }
}

/**
 * The body of `POST /1/submit-listens`. A null [listenedAtEpochSeconds] makes it `playing_now`,
 * which per the JSON docs must carry no `listened_at`; anything else is a `single` listen.
 * Null when the artist or track name is blank.
 */
internal fun listenPayload(
    track: ListenBrainzTrack,
    listenedAtEpochSeconds: Long?,
): JsonObject? {
    if (track.artist.isBlank() || track.track.isBlank()) return null
    return buildJsonObject {
        put("listen_type", if (listenedAtEpochSeconds == null) "playing_now" else "single")
        putJsonArray("payload") { add(listenObject(track, listenedAtEpochSeconds)) }
    }
}

/** An `import` body for [listens] (track, when it started). Null when none has both names. */
internal fun importPayload(listens: List<Pair<ListenBrainzTrack, Long>>): JsonObject? {
    val usable = listens.filter { (track, _) -> track.artist.isNotBlank() && track.track.isNotBlank() }
    if (usable.isEmpty()) return null
    return buildJsonObject {
        put("listen_type", "import")
        putJsonArray("payload") { usable.forEach { (track, at) -> add(listenObject(track, at)) } }
    }
}

private fun listenObject(
    track: ListenBrainzTrack,
    listenedAtEpochSeconds: Long?,
): JsonObject =
    buildJsonObject {
        listenedAtEpochSeconds?.let { put("listened_at", it) }
        putJsonObject("track_metadata") {
            put("artist_name", track.artist)
            put("track_name", track.track)
            track.album?.takeIf { it.isNotBlank() }?.let { put("release_name", it) }
            putJsonObject("additional_info") {
                track.durationSeconds?.takeIf { it > 0 }?.let { put("duration_ms", it * 1000L) }
                put("media_player", CLIENT_NAME)
                put("submission_client", CLIENT_NAME)
                put("music_service", "music.youtube.com")
                track.videoId?.let { put("origin_url", "https://music.youtube.com/watch?v=$it") }
            }
        }
    }
