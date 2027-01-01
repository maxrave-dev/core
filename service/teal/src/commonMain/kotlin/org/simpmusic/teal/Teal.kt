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

package org.simpmusic.teal

import com.maxrave.ktorext.getEngine
import com.maxrave.logger.Logger
import io.ktor.client.HttpClient
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.parameter
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsText
import io.ktor.content.TextContent
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.Url
import io.ktor.http.isSuccess
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import kotlin.coroutines.cancellation.CancellationException
import kotlin.random.Random
import kotlin.time.ExperimentalTime
import kotlin.time.Instant

// teal.fm keeps plays as records in the user's own AT Protocol repository, written with an app
// password (no app key at all), so this module ships in every build. Lexicons read on 2026-12-20 from
// teal-fm/teal: fm.teal.feed.play (record key TID) and fm.teal.actor.status (record key "self").
// Written after Metrolist's TealFm.kt (GPL-3), plus the two-way handle <-> DID check the AT Protocol
// handle spec asks for before trusting a PDS with a password.

private const val TAG = "Teal"
private const val PLAY = "fm.teal.feed.play"
private const val STATUS = "fm.teal.actor.status"
private const val CLIENT_AGENT = "SimpMusic"
private const val PUBLIC_RESOLVER = "https://public.api.bsky.app/xrpc/com.atproto.identity.resolveHandle"
private const val PLC_DIRECTORY = "https://plc.directory/"

/** A verified account: [did] and [handle] confirm each other, [pdsUrl] is the HTTPS PDS its DID document names. */
data class TealAccount(
    val did: String,
    val handle: String,
    val pdsUrl: String,
)

data class TealTrack(
    val title: String,
    val artists: List<String>,
    val album: String? = null,
    val durationSeconds: Int? = null,
    val videoId: String? = null,
)

sealed interface TealOutcome {
    /** [cid] is the record's CID, kept to delete exactly this status later. */
    data class Ok(
        val cid: String? = null,
    ) : TealOutcome

    /** The app password or the account no longer works: the user must log in again. */
    data object AuthFailed : TealOutcome

    /** A conditional delete found another record there (another device wrote it), or none at all. */
    data object Superseded : TealOutcome

    data class Error(
        val message: String,
        val retryable: Boolean,
    ) : TealOutcome
}

private val json = Json { ignoreUnknownKeys = true }

private val client =
    HttpClient(getEngine()) {
        // The app password and session tokens ride in requests: never follow a redirect.
        followRedirects = false
        install(HttpTimeout) {
            connectTimeoutMillis = 15_000
            requestTimeoutMillis = 15_000
            socketTimeoutMillis = 15_000
        }
    }

/**
 * Resolves [handleInput] to a verified account, or null.
 *
 * Per the AT Protocol specs (atproto.com/specs/handle, /specs/did): the handle resolves to a DID
 * (`https://<handle>/.well-known/atproto-did`, then the public resolver, since DNS TXT is not
 * reachable from common code), the DID document's `id` is that DID, the first valid `at://` entry
 * of `alsoKnownAs` is this handle, and the `#atproto_pds` service of type `AtprotoPersonalDataServer`
 * has an HTTPS endpoint. Only then is a password ever sent there.
 */
suspend fun resolveTealAccount(handleInput: String): TealAccount? {
    val handle = handleInput.trim().removePrefix("@").lowercase()
    if (handle.isEmpty() || !handle.contains('.')) return null
    val did = resolveHandle(handle) ?: return null
    val document = didDocument(did) ?: return null
    if (document.string("id") != did) return null
    val firstHandle =
        (document["alsoKnownAs"] as? JsonArray)
            ?.mapNotNull { it.jsonPrimitive.contentOrNull }
            ?.firstOrNull { it.startsWith("at://") }
            ?.removePrefix("at://")
            ?.lowercase()
    if (firstHandle != handle) return null
    val pds =
        (document["service"] as? JsonArray)
            ?.mapNotNull { it as? JsonObject }
            ?.firstOrNull { (it.string("id") == "#atproto_pds" || it.string("id") == "$did#atproto_pds") && it.string("type") == "AtprotoPersonalDataServer" }
            ?.string("serviceEndpoint")
            ?.trimEnd('/')
            ?: return null
    if (runCatching { Url(pds).protocol.name }.getOrNull() != "https") return null
    return TealAccount(did = did, handle = handle, pdsUrl = pds)
}

private suspend fun resolveHandle(handle: String): String? {
    request { client.get("https://$handle/.well-known/atproto-did") }
        ?.takeIf { it.status.isSuccess() }
        ?.bodyAsText()
        ?.trim()
        ?.takeIf { it.startsWith("did:") }
        ?.let { return it }
    return request { client.get(PUBLIC_RESOLVER) { parameter("handle", handle) } }
        ?.takeIf { it.status.isSuccess() }
        ?.let { json.parseToJsonElement(it.bodyAsText()).jsonObject.string("did") }
        ?.takeIf { it.startsWith("did:") }
}

private suspend fun didDocument(did: String): JsonObject? {
    val url =
        when {
            did.startsWith("did:plc:") -> PLC_DIRECTORY + did
            did.startsWith("did:web:") -> "https://${did.removePrefix("did:web:")}/.well-known/did.json"
            else -> return null
        }
    return request { client.get(url) }
        ?.takeIf { it.status.isSuccess() }
        ?.let { runCatching { json.parseToJsonElement(it.bodyAsText()).jsonObject }.getOrNull() }
}

/** Checks the app password against the verified PDS. False on a wrong password or handle. */
suspend fun checkTealLogin(
    account: TealAccount,
    appPassword: String,
): Boolean = accessToken(account, appPassword) != null

/** Writes one play. [tid] is the record key, made once per play by [newTid] and kept for retries. */
suspend fun tealSubmitPlay(
    account: TealAccount,
    appPassword: String,
    track: TealTrack,
    startedAtEpochSeconds: Long,
    tid: String,
): TealOutcome =
    write(account, appPassword, "com.atproto.repo.putRecord") {
        put("repo", account.did)
        put("collection", PLAY)
        put("rkey", tid)
        put("record", playRecord(track, startedAtEpochSeconds, asRecord = true))
    }

/** Writes this device's now-playing status; the answer carries the CID to delete it by later. */
suspend fun tealPutStatus(
    account: TealAccount,
    appPassword: String,
    track: TealTrack,
    nowEpochSeconds: Long,
    expiryEpochSeconds: Long,
): TealOutcome =
    write(account, appPassword, "com.atproto.repo.putRecord") {
        put("repo", account.did)
        put("collection", STATUS)
        put("rkey", "self")
        putJsonObject("record") {
            put("\$type", STATUS)
            put("time", isoTime(nowEpochSeconds))
            put("expiry", isoTime(expiryEpochSeconds))
            put("item", playRecord(track, nowEpochSeconds, asRecord = false))
        }
    }

/**
 * Deletes the status only if it is still the record with [cid], the one this device wrote
 * (`swapRecord`, com.atproto.repo.deleteRecord). Another device's newer status answers InvalidSwap
 * and is left alone, as [TealOutcome.Superseded].
 */
suspend fun tealClearStatus(
    account: TealAccount,
    appPassword: String,
    cid: String,
): TealOutcome =
    write(account, appPassword, "com.atproto.repo.deleteRecord") {
        put("repo", account.did)
        put("collection", STATUS)
        put("rkey", "self")
        put("swapRecord", cid)
    }

/** A TID (atproto.com/specs/tid): 53 bits of microseconds and 10 random clock-id bits, base32-sortable. */
fun newTid(epochMicros: Long): String {
    val value = ((epochMicros and 0x1F_FFFF_FFFF_FFFFL) shl 10) or Random.nextLong(0, 1024)
    val alphabet = "234567abcdefghijklmnopqrstuvwxyz"
    val out = CharArray(13)
    var v = value
    for (i in 12 downTo 0) {
        out[i] = alphabet[(v and 31).toInt()]
        v = v ushr 5
    }
    return out.concatToString()
}

/** A play record, or with [asRecord] false the `fm.teal.feed.defs#playView` a status carries. */
private fun playRecord(
    track: TealTrack,
    startedAtEpochSeconds: Long,
    asRecord: Boolean,
): JsonObject =
    buildJsonObject {
        if (asRecord) put("\$type", PLAY)
        put("trackName", track.title)
        putJsonArray("artists") { track.artists.forEach { add(buildJsonObject { put("artistName", it) }) } }
        track.album?.takeIf { it.isNotBlank() }?.let { put("releaseName", it) }
        track.durationSeconds?.takeIf { it > 0 }?.let { put("duration", it) }
        track.videoId?.let { put("originUri", "https://music.youtube.com/watch?v=$it") }
        put("musicServiceUri", "https://music.youtube.com")
        put("submissionClientAgent", CLIENT_AGENT)
        put("playedTime", isoTime(startedAtEpochSeconds))
    }

private suspend fun write(
    account: TealAccount,
    appPassword: String,
    method: String,
    body: kotlinx.serialization.json.JsonObjectBuilder.() -> Unit,
): TealOutcome {
    val token = accessToken(account, appPassword) ?: return TealOutcome.AuthFailed
    val response =
        request {
            client.post("${account.pdsUrl}/xrpc/$method") {
                header(HttpHeaders.Authorization, "Bearer $token")
                setBody(TextContent(buildJsonObject(body).toString(), ContentType.Application.Json))
            }
        } ?: return TealOutcome.Error("Network error", retryable = true)
    val text = response.bodyAsText()
    val answer = runCatching { json.parseToJsonElement(text).jsonObject }.getOrNull()
    return when {
        response.status.isSuccess() -> TealOutcome.Ok(cid = answer?.string("cid"))
        answer?.string("error") == "InvalidSwap" -> TealOutcome.Superseded
        response.status.value == 401 -> TealOutcome.AuthFailed
        else -> TealOutcome.Error("HTTP ${response.status.value}: ${answer?.string("message") ?: text.take(200)}", retryable = response.status.value == 429 || response.status.value >= 500)
    }
}

// shortcut: a new session per write, which is one extra request per play; an app password session
// can be cached and refreshed once a teal.fm user reports the extra traffic matters.
private suspend fun accessToken(
    account: TealAccount,
    appPassword: String,
): String? {
    val response =
        request {
            client.post("${account.pdsUrl}/xrpc/com.atproto.server.createSession") {
                setBody(
                    TextContent(
                        buildJsonObject {
                            put("identifier", account.did)
                            put("password", appPassword)
                        }.toString(),
                        ContentType.Application.Json,
                    ),
                )
            }
        } ?: return null
    if (!response.status.isSuccess()) {
        Logger.w(TAG, "createSession failed: HTTP ${response.status.value}")
        return null
    }
    return runCatching { json.parseToJsonElement(response.bodyAsText()).jsonObject.string("accessJwt") }.getOrNull()
}

private suspend fun request(block: suspend () -> HttpResponse): HttpResponse? =
    try {
        block()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Logger.w(TAG, "Request failed: ${e.message}")
        null
    }

private fun JsonObject.string(key: String): String? = (this[key] as? JsonElement)?.jsonPrimitive?.contentOrNull

/** RFC 3339 UTC, as the lexicons' `datetime` format asks. */
@OptIn(ExperimentalTime::class)
internal fun isoTime(epochSeconds: Long): String = Instant.fromEpochSeconds(epochSeconds).toString()
