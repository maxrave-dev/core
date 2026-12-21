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

package com.maxrave.data.radio

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import com.maxrave.domain.manager.DataStoreManager
import com.maxrave.kotlinytmusicscraper.YouTube
import com.maxrave.logger.Logger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlin.concurrent.Volatile
import kotlin.time.Clock
import kotlin.time.ExperimentalTime

private const val TAG = "AiArtistFilter"

/** AiSList passed 1 MB in November 2026; anything far past that is not the list. */
private const val MAX_LIST_CHARACTERS = 8 * 1024 * 1024
private const val REFRESH_INTERVAL_MS = 24L * 60 * 60 * 1000

private val KEYS = stringPreferencesKey("keys")
private val UPDATED_AT = longPreferencesKey("updated_at")

/**
 * Skips songs by AI channels in radios and in the queue Endless queue extends, while
 * [DataStoreManager.skipAiArtists] is on. The list is AiSList's blocklist, the community list
 * Metrolist and ArchiveTune use (github.com/Override92/AiSList, CC BY-NC 4.0): fetched at run
 * time, once a day at most and only while the setting is on, never shipped in the app.
 *
 * AiSList names channels by `@handle` only, never by channel id, so a credit matches when its name
 * and a handle agree once both keep letters and digits only, in lower case (ArchiveTune's rule;
 * Metrolist's "@" + name never matches a name with a space). Measured against the 4,750 artists
 * in one real listening history: 3 matches, all AI or re-upload channels, no real artist.
 *
 * The normalised keys live in a preferences file of their own, outside the settings backup.
 */
class AiArtistFilter(
    private val youTube: YouTube,
    private val dataStoreManager: DataStoreManager,
    private val store: DataStore<Preferences>,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val mutex = Mutex()
    private val refreshing = Mutex()

    /** Null until read from the file; empty while the setting is off or nothing was fetched yet. */
    @Volatile
    private var keys: Set<String>? = null

    init {
        scope.launch {
            dataStoreManager.skipAiArtists.distinctUntilChanged().collect { skip ->
                if (skip == DataStoreManager.TRUE) refreshIfStale() else clear()
            }
        }
    }

    /**
     * [items] without the ones credited to an AI channel. A page that would be left with nothing is
     * kept as it came, as `preferAudioWhenRadioAudioOnly` does: a radio that plays beats one that
     * stops.
     */
    suspend fun <T> skipAiArtists(
        items: List<T>,
        artistNames: (T) -> List<String>,
    ): List<T> {
        if (items.isEmpty() || dataStoreManager.skipAiArtists.first() != DataStoreManager.TRUE) return items
        scope.launch { refreshIfStale() }
        val list = loadedKeys()
        if (list.isEmpty()) return items
        val kept = items.filterNot { item -> artistNames(item).any { name -> normalizeAiArtistKey(name)?.let { it in list } == true } }
        if (kept.size != items.size) Logger.d(TAG, "Skipped ${items.size - kept.size} of ${items.size} songs by AI channels")
        return kept.ifEmpty { items }
    }

    private suspend fun loadedKeys(): Set<String> =
        keys ?: mutex.withLock {
            keys ?: parseAiArtistKeys(store.data.first()[KEYS].orEmpty()).also { keys = it }
        }

    /** One download at a time; [mutex] is not held across it, so a radio never waits on the network. */
    @OptIn(ExperimentalTime::class)
    private suspend fun refreshIfStale() {
        val now = Clock.System.now().toEpochMilliseconds()
        val stored = store.data.first()
        if (!stored[KEYS].isNullOrEmpty() && now - (stored[UPDATED_AT] ?: 0L) < REFRESH_INTERVAL_MS) return
        if (!refreshing.tryLock()) return
        try {
            val text =
                youTube.getAiArtistBlocklist().getOrElse {
                    Logger.w(TAG, "AiSList refresh failed, keeping ${keys?.size ?: 0} cached: ${it.message}")
                    return
                }
            val parsed = if (text.length <= MAX_LIST_CHARACTERS) parseAiArtistKeys(text) else emptySet()
            if (parsed.isEmpty()) {
                Logger.w(TAG, "AiSList answered ${text.length} characters with no usable entry, keeping ${keys?.size ?: 0}")
                return
            }
            mutex.withLock {
                // A switch flipped off while this downloaded must not leave a list behind.
                if (dataStoreManager.skipAiArtists.first() != DataStoreManager.TRUE) return
                store.edit {
                    it[KEYS] = parsed.joinToString("\n")
                    it[UPDATED_AT] = now
                }
                keys = parsed
            }
            Logger.i(TAG, "AiSList updated: ${parsed.size} channels")
        } finally {
            refreshing.unlock()
        }
    }

    private suspend fun clear() {
        mutex.withLock {
            keys = emptySet()
            if (store.data.first().asMap().isNotEmpty()) store.edit { it.clear() }
        }
    }
}

/**
 * One handle or artist name as the two are compared: letters and digits only, lower case. Null
 * for anything under three characters — a handle that short ("@s" is on the list) would match
 * names that have nothing to do with it.
 */
internal fun normalizeAiArtistKey(value: String): String? =
    value
        .removePrefix("@")
        .filter { it.isLetterOrDigit() }
        .lowercase()
        .takeIf { it.length >= 3 }

/** The `@handle` lines of an AiSList file (stored keys are one per line too, and pass unchanged). */
internal fun parseAiArtistKeys(text: String): Set<String> =
    text
        .lineSequence()
        .map { it.trim() }
        .filter { it.isNotEmpty() && !it.startsWith("!") }
        .mapNotNull(::normalizeAiArtistKey)
        .toSet()
