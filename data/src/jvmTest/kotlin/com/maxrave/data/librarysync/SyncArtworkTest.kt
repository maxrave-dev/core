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

import com.maxrave.data.artwork.ArtworkStore
import com.maxrave.data.artwork.pickedCoverName
import com.maxrave.data.db.SyncDao
import kotlinx.coroutines.runBlocking
import okio.FileSystem
import okio.Path.Companion.toOkioPath
import java.io.File
import java.lang.reflect.Proxy
import java.nio.file.Files
import kotlin.io.encoding.Base64
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

private const val MB = 1024 * 1024

class SyncArtworkTest {
    private val home = Files.createTempDirectory("sync-artwork").toFile()
    private val opened = mutableListOf<ArtworkStore>()

    /** One device: its folder, and the covers its playlists name. */
    private inner class Side(
        name: String,
    ) {
        val rows = mutableListOf<String>()
        val store =
            ArtworkStore(File(home, "$name/artwork").toOkioPath(), File(home, "$name/old").toOkioPath(), FileSystem.SYSTEM).also { opened += it }
        private val dao =
            Proxy.newProxyInstance(SyncDao::class.java.classLoader, arrayOf(SyncDao::class.java)) { _, method, _ ->
                if (method.name == "pickedCovers") rows.toList() else error("${method.name} is not part of this")
            } as SyncDao
        val artwork = SyncArtwork(dao, store)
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
        opened.forEach { it.close() }
        home.deleteRecursively()
    }

    @Test
    fun thePictureThatIsMissingComesOver() =
        runBlocking<Unit> {
            val (phone, computer) = Side("phone") to Side("computer")
            val picture = jpeg(1)
            val name = pickedCoverName(picture)
            phone.store.write(name, picture)
            phone.rows += "simpmusic-artwork:$name"
            // What a sync of an older version left here: the path of a file on the phone.
            computer.rows += "file:/data/user/0/app/files/playlist_covers/$name"

            assertEquals(emptyList(), phone.artwork.missing())
            assertEquals(listOf(name), computer.artwork.missing())
            assertEquals(1, computer.artwork.receive(phone.artwork.pictures(computer.artwork.missing())))
            assertEquals(emptyList(), computer.artwork.missing())
            assertTrue(computer.store.read(name).contentEquals(picture))
        }

    @Test
    fun aCoverGoesOutUnderItsNameOnlyOnceItsPictureIsHere() =
        runBlocking<Unit> {
            val side = Side("one")
            val name = pickedCoverName(jpeg(2))
            val path = "file:/Users/me/.simpmusic/playlist_covers/$name"
            assertEquals(path, side.artwork.outgoing(path))
            side.store.write(name, jpeg(2))
            assertEquals("simpmusic-artwork:$name", side.artwork.outgoing(path))
            assertEquals("https://example.com/a.jpg", side.artwork.outgoing("https://example.com/a.jpg"))
            assertEquals(null, side.artwork.outgoing(null))
        }

    @Test
    fun aMessageCarriesTwoMegabytesAndAtLeastOnePicture() =
        runBlocking<Unit> {
            val side = Side("one")
            val pictures = listOf(3 * MB, MB, MB / 2, MB).mapIndexed { index, size -> jpeg(index + 1, size) }
            val names = pictures.map { picture -> pickedCoverName(picture).also { side.store.write(it, picture) } }
            assertEquals(names.take(1), side.artwork.pictures(names).keys.toList())
            assertEquals(names.subList(1, 3), side.artwork.pictures(names.drop(1)).keys.toList())
            assertEquals(emptyMap(), side.artwork.pictures(listOf("cover_1.jpg", "../cover_2.jpg", "settings.preferences_pb")))
        }

    @Test
    fun onlyWhatWasAskedForAndIsWhatItsNameSaysIsTaken() =
        runBlocking<Unit> {
            val side = Side("one")
            val picture = jpeg(5)
            val name = pickedCoverName(picture)
            val text = Base64.encode(picture)
            // No playlist here names it.
            assertEquals(0, side.artwork.receive(mapOf(name to text)))
            side.rows += "simpmusic-artwork:$name"
            assertEquals(0, side.artwork.receive(mapOf("../$name" to text)))
            assertEquals(0, side.artwork.receive(mapOf(name to Base64.encode(jpeg(6)))))
            assertEquals(0, side.artwork.receive(mapOf(name to "not base64!")))
            assertEquals(emptySet(), side.store.names.value)
            assertEquals(1, side.artwork.receive(mapOf(name to text)))
            assertEquals(setOf(name), side.store.names.value)
        }
}
