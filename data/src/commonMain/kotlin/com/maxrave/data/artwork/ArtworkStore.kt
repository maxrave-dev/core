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

import com.maxrave.data.io.fileDir
import com.maxrave.data.io.fileSystem
import com.maxrave.logger.Logger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okio.FileSystem
import okio.IOException
import okio.Path
import okio.Path.Companion.toPath
import kotlin.random.Random

private const val TAG = "ArtworkStore"
private const val STAGED = ".part"

/**
 * The folder behind ArtworkRepository: one file per picture, named by [artworkName]. Plain files and
 * not a disk cache of Coil's, because on Desktop the window that draws them is another process, which
 * reads this folder. This process alone writes it, so [names] is never behind.
 */
internal class ArtworkStore(
    private val folder: Path = "${fileDir()}/artwork".toPath(),
    /** Where picked covers were kept before. Files only: their rows still name them (see [pickedName]). */
    private val oldFolder: Path = "${fileDir()}/playlist_covers".toPath(),
    private val files: FileSystem = fileSystem(),
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val _names = MutableStateFlow<Set<String>>(emptySet())

    /** What the store holds. In memory, so that a list being scrolled asks no disk for each of its covers. */
    val names: StateFlow<Set<String>> = _names.asStateFlow()

    private val opening = scope.launch { open() }

    /** Never throws: every picture of the app waits for this once, whatever became of the folder. */
    suspend fun awaitReady() = opening.join()

    fun path(name: String): Path = folder / name

    suspend fun write(
        name: String,
        bytes: ByteArray,
    ): Boolean =
        withContext(Dispatchers.IO) {
            // Opening the store deletes staged files, and would take this one for a leftover.
            awaitReady()
            val staged = folder / "$name.${Random.nextInt(0, Int.MAX_VALUE)}$STAGED"
            try {
                files.createDirectories(folder)
                files.write(staged) { write(bytes) }
                files.atomicMove(staged, path(name))
                _names.update { it + name }
                true
            } catch (error: IOException) {
                Logger.w(TAG, "$name could not be stored: ${error.message}")
                deleteQuietly(staged)
                false
            }
        }

    suspend fun read(name: String): ByteArray? =
        withContext(Dispatchers.IO) {
            try {
                files.read(path(name)) { readByteArray() }
            } catch (error: IOException) {
                Logger.w(TAG, "$name could not be read: ${error.message}")
                null
            }
        }

    suspend fun delete(name: String) =
        withContext(Dispatchers.IO) {
            _names.update { it - name }
            deleteQuietly(path(name))
        }

    fun close() = scope.cancel()

    private fun open() {
        try {
            files.createDirectories(folder)
            takeOverPickedCovers()
            val (staged, pictures) = files.list(folder).map { it.name }.partition { it.endsWith(STAGED) }
            // Left by an app that was ended while it wrote.
            staged.forEach { deleteQuietly(folder / it) }
            _names.update { it + pictures }
            Logger.i(TAG, "${pictures.size} pictures stored")
        } catch (error: Exception) {
            Logger.e(TAG, "The store could not be opened, pictures come from the cache and the network alone", error)
        }
    }

    private fun takeOverPickedCovers() {
        files.listOrNull(oldFolder).orEmpty().filter { isPickedName(it.name) }.forEach { cover ->
            try {
                files.atomicMove(cover, path(cover.name))
            } catch (error: IOException) {
                Logger.w(TAG, "${cover.name} stays where it was: ${error.message}")
            }
        }
    }

    private fun deleteQuietly(file: Path) {
        try {
            files.delete(file, mustExist = false)
        } catch (error: IOException) {
            Logger.w(TAG, "${file.name} could not be deleted: ${error.message}")
        }
    }
}
