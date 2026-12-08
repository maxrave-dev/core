package org.simpmusic.listenbrainz

import com.maxrave.ktorext.getEngine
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
private const val API = "https://api.listenbrainz.org/1/"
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

    data class Error(
        val message: String,
    ) : ListenBrainzOutcome
}

private val json = Json { ignoreUnknownKeys = true }

private val client =
    HttpClient(getEngine()) {
        install(HttpTimeout) {
            connectTimeoutMillis = 15_000
            requestTimeoutMillis = 15_000
            socketTimeoutMillis = 15_000
        }
    }

/** Checks a pasted token. `GET /1/validate-token` answers 200 either way and says so in `valid`. */
suspend fun validateToken(token: String): ListenBrainzTokenCheck =
    try {
        val response =
            client.get(API + "validate-token") {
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
): ListenBrainzOutcome = submit(token, listenPayload(track, listenedAtEpochSeconds = null))

/** Records a listen. [listenedAtEpochSeconds] is when playback started. */
suspend fun submitListen(
    token: String,
    track: ListenBrainzTrack,
    listenedAtEpochSeconds: Long,
): ListenBrainzOutcome = submit(token, listenPayload(track, listenedAtEpochSeconds))

private suspend fun submit(
    token: String,
    payload: JsonObject?,
): ListenBrainzOutcome {
    // ListenBrainz rejects a listen without both names (HTTP 400), so it is not worth sending.
    payload ?: return ListenBrainzOutcome.Error("Missing artist or track name")
    return try {
        val response: HttpResponse =
            client.post(API + "submit-listens") {
                header(HttpHeaders.Authorization, "Token ${token.trim()}")
                setBody(TextContent(payload.toString(), ContentType.Application.Json))
            }
        when {
            response.status.isSuccess() -> ListenBrainzOutcome.Ok
            response.status == HttpStatusCode.Unauthorized -> ListenBrainzOutcome.InvalidToken
            else -> ListenBrainzOutcome.Error("HTTP ${response.status.value}: ${response.bodyAsText().take(200)}")
        }
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        ListenBrainzOutcome.Error(e.message ?: e::class.simpleName.orEmpty())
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
        putJsonArray("payload") {
            add(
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
                },
            )
        }
    }
}
