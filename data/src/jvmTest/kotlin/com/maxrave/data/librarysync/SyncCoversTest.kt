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

package com.maxrave.data.librarysync

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.room.Room
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import com.maxrave.data.artwork.ArtworkStore
import com.maxrave.data.artwork.PICKED_SCHEME
import com.maxrave.data.artwork.pickedCoverName
import com.maxrave.data.artwork.pickedName
import com.maxrave.data.db.Converters
import com.maxrave.data.db.MusicDatabase
import com.maxrave.data.db.datasource.LocalDataSource
import com.maxrave.domain.data.entities.LocalPlaylistEntity
import com.maxrave.domain.data.entities.sync.SyncChangeEntity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import okio.FileSystem
import okio.Path.Companion.toOkioPath
import java.io.File
import java.nio.file.Files
import kotlin.io.encoding.Base64
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

private const val WEB = "https://lh3.googleusercontent.com/a=w544-h544"
private const val MESSAGE_LIMIT = 2 * 1024 * 1024

/** Whole runs of library sync between a phone and a computer, each with a database and a folder of its own. */
class SyncCoversTest {
    private val home = Files.createTempDirectory("sync-covers").toFile()
    private val devices = mutableListOf<Device>()

    private inner class Device(
        private val name: String,
    ) {
        private val folder = File(home, name).apply { mkdirs() }
        private val database =
            Room
                .databaseBuilder<MusicDatabase>(name = File(folder, "music.db").path)
                .addTypeConverter(Converters())
                .setDriver(BundledSQLiteDriver())
                .setQueryCoroutineContext(Dispatchers.IO)
                .build()
        private val prefs = SyncPrefs(PreferenceDataStoreFactory.create { File(folder, "sync.preferences_pb") })
        private val settings = SyncedSettings(PreferenceDataStoreFactory.create { File(folder, "settings.preferences_pb") }, prefs)
        val dao = database.getSyncDao()
        private val local = LocalDataSource(database.getDatabaseDao(), database, SyncChangeRecorder(dao, prefs))
        val store = ArtworkStore(File(folder, "artwork").toOkioPath(), File(folder, "playlist_covers").toOkioPath(), FileSystem.SYSTEM)
        val engine = SyncEngine(dao, prefs, SyncApplier(dao, local), settings, SyncArtwork(dao, store))

        init {
            devices += this
        }

        /** Stores [picture] as picked here and returns the address its playlist keeps. */
        suspend fun pick(picture: ByteArray): String {
            val cover = pickedCoverName(picture)
            assertTrue(store.write(cover, picture))
            return PICKED_SCHEME + cover
        }

        suspend fun add(
            syncId: String,
            title: String,
            thumbnail: String?,
        ) {
            local.insertLocalPlaylist(LocalPlaylistEntity(title = title, thumbnail = thumbnail, tracks = emptyList(), syncId = syncId))
        }

        fun edited(
            syncId: String,
            at: Long,
        ) = SyncChangeEntity(
            changeId = newSyncId(),
            entity = SyncKind.LOCAL_PLAYLIST,
            entityKey = syncId,
            op = SyncOp.UPSERT,
            changedAt = at,
            deviceId = name,
        )

        /** Title and cover of a playlist, and whether the cover's picture is here. */
        suspend fun shows(syncId: String): Triple<String, String?, Boolean> {
            val playlist = dao.localPlaylistBySyncId(syncId)!!
            val cover = playlist.thumbnail?.let(::pickedName)
            return Triple(playlist.title, playlist.thumbnail, cover != null && cover in store.names.value)
        }

        fun close() {
            store.close()
            database.close()
        }
    }

    /** Runs rounds until the phone says it is done, over the real JSON, and returns how many it took. */
    private suspend fun sync(
        phone: Device,
        computer: Device,
    ): Int {
        for (round in 0 until 20) {
            val request = phone.engine.nextRequest(first = round == 0)
            assertPicturesComeAlone(request.changes, request.artwork)
            val asked = syncJson.encodeToString(SyncRequest.serializer(), request)
            val reply = computer.engine.handle(syncJson.decodeFromString(SyncRequest.serializer(), asked), "phone", historyFrom = 0L, backup = {})
            assertPicturesComeAlone(reply.changes, reply.artwork)
            val answered = syncJson.encodeToString(SyncResponse.serializer(), reply)
            val more = phone.engine.applyReply(request, syncJson.decodeFromString(SyncResponse.serializer(), answered), "computer", backup = {})
            if (!more) return round + 1
        }
        error("The run does not end")
    }

    private fun assertPicturesComeAlone(
        changes: List<ChangeWire>,
        pictures: Map<String, String>,
    ) {
        assertTrue(changes.isEmpty() || pictures.isEmpty(), "pictures beside ${changes.size} changes")
        assertTrue(pictures.size <= 1 || pictures.values.sumOf { Base64.decode(it).size } <= MESSAGE_LIMIT, "too much in one message")
    }

    private fun jpeg(
        seed: Int,
        size: Int = 64,
    ) = ByteArray(size) { (it * 31 + seed).toByte() }.also {
        it[0] = -1
        it[1] = -40
        it[2] = -1
    }

    @AfterTest
    fun cleanUp() {
        devices.forEach { it.close() }
        home.deleteRecursively()
    }

    @Test
    fun aCoverPickedOnThePhoneOutlivesALaterRenameOnTheComputer() =
        runBlocking<Unit> {
            val (phone, computer) = Device("phone") to Device("computer")
            val cover = phone.pick(jpeg(1))
            phone.add("p", "Old", cover)
            phone.dao.recordPending(phone.edited("p", nowMillis()))
            computer.add("p", "New", WEB)
            // Ten minutes ahead: what the phone answers with has to win against this clock, not its own.
            val renamed = nowMillis() + 600_000
            computer.dao.recordLogged(computer.edited("p", renamed))
            // Left behind by a sync of an older version: each side has the picture of one and only the other's path
            // for the second. They are asked for while there are still changes to send, and have to wait for those.
            val onPhone = phone.pick(jpeg(2))
            phone.add("q", "On the phone", onPhone)
            computer.add("q", "On the phone", "file:/data/user/0/app/files/playlist_covers/${pickedName(onPhone)}")
            val onComputer = computer.pick(jpeg(3))
            computer.add("r", "On the computer", onComputer)
            phone.add("r", "On the computer", "file:/Users/me/.simpmusic/playlist_covers/${pickedName(onComputer)}")

            assertEquals(3, sync(phone, computer))
            assertEquals(Triple("New", cover, true), phone.shows("p"))
            assertEquals(Triple("New", cover, true), computer.shows("p"))
            assertTrue(computer.shows("q").third)
            assertTrue(phone.shows("r").third)
            assertEquals(renamed + 1, computer.dao.latest(SyncKind.LOCAL_PLAYLIST, "p")?.changedAt)
            assertEquals(1, sync(phone, computer))
        }

    @Test
    fun aCoverPickedOnTheComputerOutlivesALaterRenameOnThePhone() =
        runBlocking<Unit> {
            val (phone, computer) = Device("phone") to Device("computer")
            val cover = computer.pick(jpeg(1))
            computer.add("p", "Old", cover)
            computer.dao.recordLogged(computer.edited("p", nowMillis()))
            phone.add("p", "New", null)
            val renamed = nowMillis() + 600_000
            phone.dao.recordPending(phone.edited("p", renamed))

            assertEquals(2, sync(phone, computer))
            assertEquals(Triple("New", cover, true), phone.shows("p"))
            assertEquals(Triple("New", cover, true), computer.shows("p"))
            assertEquals(renamed + 1, computer.dao.latest(SyncKind.LOCAL_PLAYLIST, "p")?.changedAt)
            assertEquals(1, sync(phone, computer))
        }

    @Test
    fun manyPicturesGoBothWaysAfterTheChanges() =
        runBlocking<Unit> {
            val (phone, computer) = Device("phone") to Device("computer")
            for (index in 1..3) {
                phone.add("phone$index", "Phone $index", phone.pick(jpeg(index, MESSAGE_LIMIT * 3 / 4)))
                phone.dao.recordPending(phone.edited("phone$index", nowMillis()))
                computer.add("computer$index", "Computer $index", computer.pick(jpeg(index + 10, MESSAGE_LIMIT * 3 / 4)))
                computer.dao.recordLogged(computer.edited("computer$index", nowMillis()))
            }

            // The changes, then one picture each way in every round: two of them are too much for a message.
            assertEquals(4, sync(phone, computer))
            for (index in 1..3) {
                assertEquals(phone.shows("phone$index"), computer.shows("phone$index"))
                assertEquals(computer.shows("computer$index"), phone.shows("computer$index"))
                assertTrue(computer.shows("phone$index").third)
                assertTrue(phone.shows("computer$index").third)
            }
        }

    @Test
    fun aPictureNobodyHasDoesNotKeepTheRunGoing() =
        runBlocking<Unit> {
            val (phone, computer) = Device("phone") to Device("computer")
            val lost = "file:/data/user/0/app/files/playlist_covers/cover_5.jpg"
            phone.add("p", "Lost", lost)
            computer.add("p", "Lost", lost)
            computer.dao.recordLogged(computer.edited("p", nowMillis()))

            assertEquals(2, sync(phone, computer))
            assertEquals(Triple("Lost", lost, false), phone.shows("p"))
            assertEquals(1, sync(phone, computer))
        }
}
