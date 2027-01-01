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

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okio.FileSystem
import okio.Path.Companion.toOkioPath
import java.io.File
import java.nio.file.Files
import java.util.Collections
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

private const val DOWNLOADED = 3
private const val DOWNLOADING = 2
private val JPEG = byteArrayOf(-1, -40, -1, 1, 2, 3)

class ArtworkKeeperTest {
    private val home = Files.createTempDirectory("artwork-keeper").toFile()
    private val covers = MutableStateFlow<List<DownloadCover>>(emptyList())
    private val asked: MutableList<String> = Collections.synchronizedList(mutableListOf())
    private var metered = false

    /** Completed once a pass has asked what network this is, which it does after it has told old downloads from new ones. */
    private val networkAsked = CompletableDeferred<Unit>()
    private var answer: CoverAnswer = CoverAnswer.Picture(JPEG)
    private val opened = mutableListOf<ArtworkStore>()
    private val running = mutableListOf<ArtworkKeeper>()

    private fun store() =
        ArtworkStore(File(home, "artwork").toOkioPath(), File(home, "playlist_covers").toOkioPath(), FileSystem.SYSTEM).also { opened += it }

    private fun keeper(store: ArtworkStore) =
        ArtworkKeeper(
            covers = covers,
            store = store,
            metered = {
                networkAsked.complete(Unit)
                metered
            },
            offlineOnly = { false },
            // Decided before it is noted down: a test that has seen the address may change the answer.
            fetch = { address -> answer.also { asked += address } },
        ).also {
            running += it
            it.start()
        }

    private fun cover(
        id: String,
        state: Int = DOWNLOADED,
    ) = DownloadCover("https://lh3.googleusercontent.com/$id=w544-h544", state)

    private fun name(id: String) = artworkName(cover(id).address)!!

    private suspend fun ArtworkStore.becomes(vararg ids: String) =
        withTimeout(5_000) { names.first { it == ids.map(::name).toSet() } }

    @AfterTest
    fun cleanUp() {
        running.forEach { it.close() }
        opened.forEach { it.close() }
        home.deleteRecursively()
    }

    @Test
    fun theStoreFollowsTheDownloads() =
        runBlocking<Unit> {
            val store = store()
            keeper(store)
            covers.value = listOf(cover("a"), cover("b"))
            store.becomes("a", "b")
            assertTrue(File(home, "artwork/${name("a")}").readBytes().contentEquals(JPEG))
            covers.value = listOf(cover("b"))
            store.becomes("b")
            covers.value = emptyList()
            store.becomes()
        }

    @Test
    fun aPlaylistThatMissesASongKeepsItsCover() =
        runBlocking<Unit> {
            val store = store()
            keeper(store)
            covers.value = listOf(cover("a"))
            store.becomes("a")
            covers.value = listOf(cover("a", DOWNLOADING), cover("b"))
            store.becomes("a", "b")
            // Deleting comes after fetching, so "b" going is what shows that "a" has stayed.
            covers.value = listOf(cover("a", DOWNLOADING))
            store.becomes("a")
        }

    @Test
    fun whatTheUserPickedIsNeverDeleted() =
        runBlocking<Unit> {
            File(home, "playlist_covers").mkdirs()
            File(home, "playlist_covers/cover_7.jpg").writeBytes(JPEG)
            val store = store()
            store.awaitReady()
            assertEquals(setOf("cover_7.jpg"), store.names.value)
            keeper(store)
            covers.value = listOf(cover("a"))
            withTimeout(5_000) { store.names.first { name("a") in it } }
            covers.value = emptyList()
            withTimeout(5_000) { store.names.first { name("a") !in it } }
            assertEquals(setOf("cover_7.jpg"), store.names.value)
        }

    @Test
    fun downloadsFromBeforeWaitForANetworkThatCostsNothing() =
        runBlocking<Unit> {
            metered = true
            covers.value = listOf(cover("old"))
            val store = store()
            keeper(store)
            withTimeout(5_000) { networkAsked.await() }
            covers.value = listOf(cover("old"), cover("new"))
            store.becomes("new")
            assertEquals(listOf(cover("new").address), asked.toList())
        }

    @Test
    fun nothingIsDeletedWhileACoverCannotBeFetched() =
        runBlocking<Unit> {
            val store = store()
            keeper(store)
            covers.value = listOf(cover("a"))
            store.becomes("a")
            // Playing a song has given it another address, and there is no network now.
            answer = CoverAnswer.NoAnswer
            covers.value = listOf(cover("b"))
            withTimeout(5_000) { while (cover("b").address !in asked) delay(10) }
            answer = CoverAnswer.Picture(JPEG)
            covers.value = listOf(cover("a"), cover("b"))
            store.becomes("a", "b")
            // Had it been deleted meanwhile, it would have been fetched once more.
            assertEquals(1, asked.count { it == cover("a").address })
            covers.value = listOf(cover("b"))
            store.becomes("b")
        }

    @Test
    fun aCoverThatDoesNotExistCountsAsAnsweredAndIsAskedForOnce() =
        runBlocking<Unit> {
            val store = store()
            keeper(store)
            covers.value = listOf(cover("a"))
            store.becomes("a")
            answer = CoverAnswer.None
            covers.value = listOf(cover("b"))
            store.becomes()
            answer = CoverAnswer.Picture(JPEG)
            covers.value = listOf(cover("b"), cover("c"))
            store.becomes("c")
            assertEquals(1, asked.count { it == cover("b").address })
        }

    @Test
    fun aFileLeftHalfWrittenIsNotAPicture() =
        runBlocking<Unit> {
            File(home, "artwork").mkdirs()
            val staged = File(home, "artwork/${name("a")}.12.part").apply { writeBytes(JPEG) }
            val store = store()
            store.awaitReady()
            assertEquals(emptySet(), store.names.value)
            assertTrue(!staged.exists())
        }

    @Test
    fun aStoreThatCannotBeOpenedIsAnEmptyOne() =
        runBlocking<Unit> {
            File(home, "artwork").writeText("a file where the folder should be")
            val store = store()
            store.awaitReady()
            assertEquals(emptySet(), store.names.value)
            assertEquals(false, store.write("cover_1.jpg", JPEG))
        }
}
