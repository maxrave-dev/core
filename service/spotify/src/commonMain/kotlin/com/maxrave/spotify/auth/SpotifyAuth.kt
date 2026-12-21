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

package com.maxrave.spotify.auth

import com.maxrave.logger.Logger
import com.maxrave.spotify.SpotifyClient
import com.maxrave.spotify.model.response.spotify.PersonalTokenResponse
import io.ktor.client.call.body
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlin.time.Clock

/**
 * Handles advanced Spotify authentication with TOTP
 */
class SpotifyAuth(
    private val spotifyClient: SpotifyClient,
) {
    var totpSecret: Pair<Int, List<Int>>? = null

    suspend fun getTotpSecret(): Result<Boolean> =
        runCatching {
            val response = spotifyClient.getSpotifyLastestTotpSecret().body<Map<String, List<Int>>>()
            if (response.isNotEmpty()) {
                val latestDict = response.entries.last()
                val firstKey = latestDict.key.toInt()
                totpSecret = Pair(
                    firstKey,
                    latestDict.value
                )
                return@runCatching true
            } else false
        }

    /**
     * Refresh Spotify token using the new TOTP-based authentication
     * This is more reliable than the standard token method
     */
    suspend fun refreshToken(spDc: String): Result<PersonalTokenResponse> =
        runCatching {
            if (totpSecret == null) {
                // Fetch the latest TOTP secret if not already fetched
                getTotpSecret().onSuccess {
                    println("Fetched TOTP secret successfully: $totpSecret")
                }.onFailure {
                    println("Failed to fetch TOTP secret: ${it.message}")
                }
            }
            // Get server time from Spotify
            val serverTimeResponse = spotifyClient.getSpotifyServerTime(spDc)
            val serverTimeJson = Json.parseToJsonElement(serverTimeResponse.body<String>()).jsonObject
            val serverTime =
                serverTimeJson["serverTime"]?.jsonPrimitive?.longOrNull
                    ?: throw Exception("Failed to get server time")
            println("Server time: $serverTime")

            // Generate TOTP secret and OTP value
            val otpValue = SpotifyTotp.at(serverTime * 1000L, totpSecret ?: SpotifyTotp.TOTP_SECRET_V22)
            println("Generated OTP: $otpValue")

            val sTime = "$serverTime"
            val cTime = "$serverTime"

            // First try with transport mode
            var response =
                try {
                    spotifyClient.getSpotifyAccessToken(
                        spdc = spDc,
                        otpValue = otpValue,
                        reason = "transport",
                        sTime = sTime,
                        cTime = cTime,
                        totpVersion = totpSecret?.first ?: SpotifyTotp.TOTP_SECRET_V22.first,
                    )
                } catch (e: Exception) {
                    e.printStackTrace()
                    null
                }

            var tokenData =
                try {
                    response?.body<PersonalTokenResponse>()
                } catch (e: Exception) {
                    e.printStackTrace()
                    null
                }

            // Check if token is valid (should be 374 characters)
            if (tokenData?.accessToken?.length != 374) {
                // Retry with init mode
                response =
                    spotifyClient.getSpotifyAccessToken(
                        spdc = spDc,
                        otpValue = otpValue,
                        reason = "init",
                        sTime = sTime,
                        cTime = cTime,
                        totpVersion = totpSecret?.first ?: SpotifyTotp.TOTP_SECRET_V22.first,
                    )
                tokenData = response.body<PersonalTokenResponse>()
            }

            // Validate token
            if (tokenData.accessToken.isEmpty()) {
                throw Exception("Unsuccessful token request")
            }

            if (tokenData.isAnonymous) {
                // An expired or revoked sp_dc is still answered, with a guest token that lyrics refuse.
                Logger.e("Auth", "Spotify: sp_dc is no longer valid (anonymous token) — the user must log in to Spotify again")
            } else {
                val minutesLeft = (tokenData.accessTokenExpirationTimestampMs - Clock.System.now().toEpochMilliseconds()) / 60_000
                Logger.i("Auth", "Spotify: token refreshed, valid for $minutesLeft min")
            }
            tokenData
        }.onFailure { Logger.e("Auth", "Spotify: token refresh failed: ${it.message}") }
}