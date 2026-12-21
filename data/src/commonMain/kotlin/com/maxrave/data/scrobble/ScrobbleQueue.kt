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

package com.maxrave.data.scrobble

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import kotlinx.coroutines.flow.first
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** A play a service could not take when it happened, with when its playback started. */
@Serializable
internal data class PendingScrobble(
    val artist: String,
    val track: String,
    val album: String? = null,
    val albumArtist: String? = null,
    val durationSeconds: Int? = null,
    val videoId: String? = null,
    val startedAtEpochSeconds: Long,
    /** teal.fm only: the record key made once for this play, so a resend writes the same record. */
    val tid: String? = null,
    /** teal.fm only: all the play's artists, in order. */
    val artists: List<String>? = null,
)

/**
 * Plays waiting for Last.fm, ListenBrainz, Libre.fm or teal.fm, oldest first, one list per service, in a preferences
 * file of its own: it is not in the settings backup, so a restored backup never resends another
 * device's plays. Each list belongs to the account it was recorded for and is dropped as soon as
 * another account asks for it, so a play never lands on the wrong profile.
 */
internal class ScrobbleQueue(
    private val store: DataStore<Preferences>,
) {
    enum class Service(
        key: String,
    ) {
        LASTFM("lastfm"),
        LISTENBRAINZ("listenbrainz"),
        LIBREFM("librefm"),
        TEAL("teal"),
        ;

        val account = stringPreferencesKey("${key}_account")
        val pending = stringPreferencesKey("${key}_pending")
    }

    private val json = Json { ignoreUnknownKeys = true }

    /** What is waiting for [account], oldest first. Another account's list is dropped first. */
    suspend fun pending(
        service: Service,
        account: String,
    ): List<PendingScrobble> {
        val stored = store.data.first()
        if (stored[service.account] != account) {
            if (stored[service.pending] != null) store.edit { it.remove(service.pending) }
            return emptyList()
        }
        return decode(stored[service.pending])
    }

    /** Adds [play] at the end. Past [MAX_PENDING] the oldest plays go first. */
    suspend fun add(
        service: Service,
        account: String,
        play: PendingScrobble,
    ) {
        store.edit { prefs ->
            val current = if (prefs[service.account] == account) decode(prefs[service.pending]) else emptyList()
            prefs[service.account] = account
            prefs[service.pending] = json.encodeToString((current + play).takeLast(MAX_PENDING))
        }
    }

    /** Small values kept with the queue, outside the settings backup (teal.fm's status record of this device). */
    suspend fun note(key: String): String? = store.data.first()[stringPreferencesKey(key)]

    suspend fun setNote(
        key: String,
        value: String?,
    ) {
        store.edit { prefs -> if (value == null) prefs.remove(stringPreferencesKey(key)) else prefs[stringPreferencesKey(key)] = value }
    }

    /** Removes the oldest [count] plays, the ones just sent. */
    suspend fun dropFirst(
        service: Service,
        count: Int,
    ) {
        store.edit { prefs ->
            val rest = decode(prefs[service.pending]).drop(count)
            if (rest.isEmpty()) prefs.remove(service.pending) else prefs[service.pending] = json.encodeToString(rest)
        }
    }

    private fun decode(text: String?): List<PendingScrobble> =
        text?.let { runCatching { json.decodeFromString<List<PendingScrobble>>(it) }.getOrNull() }.orEmpty()

    companion object {
        /** About a day of nonstop listening; offline longer than that, the oldest plays go. */
        const val MAX_PENDING = 500
    }
}
