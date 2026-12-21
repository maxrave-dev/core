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

package org.simpmusic.librefm

import com.maxrave.ktorext.getEngine
import com.maxrave.logger.Logger
import io.ktor.client.HttpClient
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.request.forms.submitForm
import io.ktor.client.statement.bodyAsText
import io.ktor.http.Parameters
import io.ktor.http.encodeURLParameter
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okio.ByteString.Companion.encodeUtf8
import kotlin.coroutines.cancellation.CancellationException
import kotlin.time.Duration.Companion.minutes
import kotlin.time.TimeSource

// Libre.fm (GNU FM) speaks Last.fm's 2.0 API at its own address and does not check the API key, so
// this module needs no secret and ships in every build. It is a separate module from `lastfm` on
// purpose: a FOSS build carries no Last.fm code (see `lastfm-empty`).
// Measured 2026-12-20: auth.getToken answered with any 32-character key, and auth.getMobileSession
// with a bad token answered error 4 "Invalid authentication token supplied", exactly as Last.fm does.

private const val TAG = "Librefm"
private const val ENDPOINT = "https://libre.fm/2.0/"

// GNU FM wants a 32-character key and secret but checks neither; these only identify the client.
private const val API_KEY = "simpmusicsimpmusicsimpmusicsimpm"
private const val API_SECRET = "simpmusicsimpmusicsimpmusicsimpm"

/** Where Libre.fm sends the user back after they grant access; routed in App.kt and DesktopDeepLinkHandler. */
const val LIBREFM_CALLBACK = "simpmusic://librefm-auth"

/** Libre.fm's limit on one `track.scrobble` request, the same as Last.fm's. */
const val MAX_LIBREFM_BATCH = 50

data class LibrefmSession(
    val username: String,
    val sessionKey: String,
)

data class LibrefmTrack(
    val artist: String,
    val track: String,
    val album: String? = null,
    val albumArtist: String? = null,
    val durationSeconds: Int? = null,
)

data class LibrefmScrobble(
    val track: LibrefmTrack,
    val startedAtEpochSeconds: Long,
)

/** Same shape as Last.fm's outcome: code 9 is a dead session, 11/16/29 are worth retrying, -1 is no network. */
sealed interface LibrefmOutcome {
    data object Ok : LibrefmOutcome

    data class Error(
        val code: Int,
        val message: String,
    ) : LibrefmOutcome {
        val needsReauth: Boolean get() = code == 9
        val retryable: Boolean get() = code == -1 || code == 11 || code == 16 || code == 29
    }
}

private val json = Json { ignoreUnknownKeys = true }

private val client =
    HttpClient(getEngine()) {
        // The session key rides in every request: never follow a redirect to another host.
        followRedirects = false
        install(HttpTimeout) {
            connectTimeoutMillis = 15_000
            requestTimeoutMillis = 15_000
            socketTimeoutMillis = 15_000
        }
    }

/** The page where the user grants access; Libre.fm then opens [LIBREFM_CALLBACK] with `?token=`. */
fun librefmAuthorizeUrl(): String {
    pendingLoginAt = TimeSource.Monotonic.markNow()
    return "https://libre.fm/api/auth/?api_key=$API_KEY&cb=${LIBREFM_CALLBACK.encodeURLParameter()}"
}

// Libre.fm's callback carries no state to check it against, so a callback link is only taken while a
// login this process started is waiting for it: a link opened from anywhere else cannot switch accounts.
@kotlin.concurrent.Volatile
private var pendingLoginAt: TimeSource.Monotonic.ValueTimeMark? = null

/** True once, for a callback that arrives within 15 minutes of [librefmAuthorizeUrl]. */
fun consumePendingLibrefmLogin(): Boolean {
    val started = pendingLoginAt ?: return false
    pendingLoginAt = null
    return started.elapsedNow() < 15.minutes
}

/** Trades the token from the callback for a session key; null when Libre.fm refused it. */
suspend fun completeLibrefmLogin(token: String): LibrefmSession? {
    val response = call(mapOf("method" to "auth.getSession", "api_key" to API_KEY, "token" to token)) ?: return null
    response.errorOrNull()?.let {
        Logger.e(TAG, "auth.getSession failed: ${it.code} ${it.message}")
        return null
    }
    val session = response["session"]?.jsonObject ?: return null
    val name = session.string("name") ?: return null
    val key = session.string("key") ?: return null
    return LibrefmSession(username = name, sessionKey = key)
}

suspend fun librefmUpdateNowPlaying(
    sessionKey: String,
    track: LibrefmTrack,
): LibrefmOutcome {
    val params =
        buildMap {
            put("method", "track.updateNowPlaying")
            put("api_key", API_KEY)
            put("sk", sessionKey)
            put("artist", track.artist)
            put("track", track.track)
            track.album?.takeIf { it.isNotBlank() }?.let { put("album", it) }
            track.durationSeconds?.takeIf { it > 0 }?.let { put("duration", it.toString()) }
        }
    val response = call(params) ?: return LibrefmOutcome.Error(-1, "Network error")
    return response.errorOrNull() ?: LibrefmOutcome.Ok
}

/** One play, or up to [MAX_LIBREFM_BATCH] cached plays, indexed `artist[0]`, `artist[1]`… */
suspend fun librefmScrobble(
    sessionKey: String,
    plays: List<LibrefmScrobble>,
): LibrefmOutcome {
    require(plays.size in 1..MAX_LIBREFM_BATCH)
    val params =
        buildMap {
            put("method", "track.scrobble")
            put("api_key", API_KEY)
            put("sk", sessionKey)
            plays.forEachIndexed { i, play ->
                put("artist[$i]", play.track.artist)
                put("track[$i]", play.track.track)
                put("timestamp[$i]", play.startedAtEpochSeconds.toString())
                play.track.album?.takeIf { it.isNotBlank() }?.let { put("album[$i]", it) }
                play.track.albumArtist?.takeIf { it.isNotBlank() }?.let { put("albumArtist[$i]", it) }
                play.track.durationSeconds?.takeIf { it > 0 }?.let { put("duration[$i]", it.toString()) }
            }
        }
    val response = call(params) ?: return LibrefmOutcome.Error(-1, "Network error")
    response.errorOrNull()?.let { return it }
    val scrobbles = response["scrobbles"]?.jsonObject ?: return LibrefmOutcome.Ok
    val entries =
        when (val entry = scrobbles["scrobble"]) {
            is JsonArray -> entry.mapNotNull { it as? JsonObject }
            is JsonObject -> listOf(entry)
            else -> emptyList()
        }
    entries.forEach { entry ->
        val ignored = entry["ignoredMessage"]?.jsonObject ?: return@forEach
        val code = ignored.string("code")?.toIntOrNull() ?: return@forEach
        if (code != 0) Logger.w(TAG, "Scrobble ignored ($code): ${ignored.string("#text").orEmpty()}")
    }
    return LibrefmOutcome.Ok
}

/** Same signature rule as Last.fm: params by name, `<name><value>`, secret appended, MD5; `format` left out. */
private fun sign(params: Map<String, String>): String =
    params.entries
        .sortedBy { it.key }
        .joinToString(separator = "") { "${it.key}${it.value}" }
        .plus(API_SECRET)
        .encodeUtf8()
        .md5()
        .hex()

private suspend fun call(params: Map<String, String>): JsonObject? =
    try {
        val signed = params + ("api_sig" to sign(params)) + ("format" to "json")
        val body =
            client
                .submitForm(
                    url = ENDPOINT,
                    formParameters = Parameters.build { signed.forEach { (key, value) -> append(key, value) } },
                ).bodyAsText()
        json.parseToJsonElement(body).jsonObject
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Logger.e(TAG, "Request failed: ${e.message}")
        null
    }

private fun JsonObject.string(key: String): String? = this[key]?.jsonPrimitive?.content

private fun JsonObject.errorOrNull(): LibrefmOutcome.Error? {
    val code = string("error")?.toIntOrNull() ?: return null
    return LibrefmOutcome.Error(code, string("message") ?: "Unknown Libre.fm error")
}
