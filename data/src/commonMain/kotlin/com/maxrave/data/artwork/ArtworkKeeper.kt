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

package com.maxrave.data.artwork

import com.maxrave.domain.data.entities.DownloadState
import com.maxrave.ktorext.getEngine
import com.maxrave.ktorext.network.AppNetwork
import com.maxrave.logger.Logger
import io.ktor.client.HttpClient
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.request.get
import io.ktor.client.statement.readRawBytes
import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.cancel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.launch

private const val TAG = "ArtworkKeeper"
private const val AT_ONCE = 4
private const val REQUEST_TIMEOUT_MS = 30_000L

/** What a server said about one cover. */
internal sealed interface CoverAnswer {
    class Picture(
        val bytes: ByteArray,
    ) : CoverAnswer

    /** It has none, and asking again will not change that. */
    data object None : CoverAnswer

    /** Nobody answered: no network, or a server in trouble. */
    data object NoAnswer : CoverAnswer
}

/**
 * Keeps the covers of downloads in the [store]: fetches the ones that are missing and deletes the ones
 * no download wants any more. It looks at the state every download handler writes to the database, so a
 * download, a removal, Smart downloads and a library from before this existed all come the same way.
 * Covers the user picked are never deleted: a backup made earlier may still name them.
 */
internal class ArtworkKeeper(
    private val covers: Flow<List<DownloadCover>>,
    private val store: ArtworkStore,
    private val metered: () -> Boolean,
    private val offlineOnly: suspend () -> Boolean = {
        AppNetwork.awaitLoaded()
        AppNetwork.current.offlineOnly
    },
    private val fetch: suspend (address: String) -> CoverAnswer = CoverFetcher()::fetch,
) {
    private val scope =
        CoroutineScope(
            SupervisorJob() + Dispatchers.IO +
                // The database closes under it when a backup is restored.
                CoroutineExceptionHandler { _, error -> Logger.w(TAG, "Stopped: ${error.message}") },
        )
    private val latest = MutableStateFlow<List<DownloadCover>?>(null)

    /** Missing already when the app started: downloads from before. They wait for a network that costs nothing. */
    private var backlog: Set<String>? = null

    /** Covers that cannot be had, not asked for again in this run. */
    private val nowhere = mutableSetOf<String>()

    fun start() {
        scope.launch { covers.collect { latest.value = it } }
        scope.launch {
            store.awaitReady()
            latest.filterNotNull().collect(::pass)
        }
    }

    fun close() = scope.cancel()

    /** Ends early when the downloads have changed meanwhile: [start] then comes again with what they are now. */
    private suspend fun pass(rows: List<DownloadCover>) {
        val wanted = mutableMapOf<String, String>()
        val kept = mutableSetOf<String>()
        rows.forEach { row ->
            val name = artworkName(row.address) ?: return@forEach
            // A downloaded playlist goes back to "downloading" while one song of it is missing, and keeps its cover.
            kept += name
            if (row.downloadState == DownloadState.STATE_DOWNLOADED && !isPickedName(name)) wanted.getOrPut(name) { row.address }
        }
        val missing = wanted.filterKeys { it !in store.names.value && it !in nowhere }
        val before = backlog ?: missing.keys.toSet().also { backlog = it }
        var answered = true
        if (missing.isNotEmpty()) {
            if (offlineOnly()) return
            // What was downloaded just now first, on any network, as the song itself was.
            val (old, new) = missing.entries.partition { it.key in before }
            val now = if (metered()) new else new + old
            answered = now.size == missing.size
            for (chunk in now.chunked(AT_ONCE)) {
                val answers = fetchAll(chunk.map { it.toPair() })
                if (answers.any { it is CoverAnswer.NoAnswer }) answered = false
                if (answers.all { it is CoverAnswer.NoAnswer }) break
                if (latest.value != rows) return
            }
        }
        // Only once every cover that is wanted is here or cannot be had: playing a song can give it another
        // address while there is no network, and the picture under the old one is then all there is.
        if (answered) store.names.value.filter { it !in kept && !isPickedName(it) }.forEach { store.delete(it) }
    }

    private suspend fun fetchAll(covers: List<Pair<String, String>>): List<CoverAnswer> =
        coroutineScope {
            covers
                .map { (name, address) ->
                    async {
                        val answer = fetch(address)
                        // One that cannot be written (a full disk) is not fetched over and over in this run.
                        if (answer is CoverAnswer.Picture && !store.write(name, answer.bytes)) CoverAnswer.None else answer
                    }
                }.awaitAll()
                .also { answers -> covers.zip(answers).forEach { (cover, answer) -> if (answer is CoverAnswer.None) nowhere += cover.first } }
        }
}

/** Fetches a cover through the app's network settings (proxy, Secure DNS), as every request goes. */
internal class CoverFetcher {
    private val client by lazy {
        HttpClient(getEngine()) {
            expectSuccess = false
            install(HttpTimeout) { requestTimeoutMillis = REQUEST_TIMEOUT_MS }
        }
    }

    suspend fun fetch(address: String): CoverAnswer {
        for (url in fetchAddresses(address)) {
            try {
                val response = client.get(url)
                if (response.status == HttpStatusCode.OK) {
                    val bytes = response.readRawBytes()
                    if (isPicture(bytes)) return CoverAnswer.Picture(bytes)
                } else if (response.status.value >= 500 || response.status == HttpStatusCode.TooManyRequests) {
                    return CoverAnswer.NoAnswer
                }
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                Logger.d(TAG, "No answer for a cover: ${error.message}")
                return CoverAnswer.NoAnswer
            }
        }
        return CoverAnswer.None
    }
}
