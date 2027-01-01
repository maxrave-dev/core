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
import com.maxrave.data.artwork.PICKED_SCHEME
import com.maxrave.data.artwork.isJpeg
import com.maxrave.data.artwork.isPickedName
import com.maxrave.data.artwork.pickedCoverName
import com.maxrave.data.artwork.pickedName
import com.maxrave.data.db.SyncDao
import com.maxrave.logger.Logger
import kotlin.io.encoding.Base64

private const val TAG = "LibrarySync"

/** A whole request has two minutes (PairedSyncClient): enough for this much on a slow link. */
private const val PICTURES_PER_MESSAGE = 2 * 1024 * 1024

/** The app cuts covers to 1024 by 1024, far below this. */
private const val LARGEST_PICTURE = 4 * 1024 * 1024

/**
 * The cover a local playlist has once the other side's change is applied. A playlist's newest change wins
 * whole, its cover included, but null or a web address is never a choice against a cover picked here: only
 * the picker sets one, and no screen takes one away. What an older version sends is a path of its own
 * ([pickedName] reads it too), stored as it came so that it can read it when it comes back.
 */
internal fun coverAfter(
    here: String?,
    incoming: String?,
): String? =
    when {
        incoming != null && pickedName(incoming) != null -> incoming
        !here.isNullOrBlank() && !here.isWebAddress() -> here
        incoming != null && incoming.isWebAddress() -> incoming
        else -> here
    }

private fun String.isWebAddress() = startsWith("http://") || startsWith("https://")

/**
 * The pictures of picked covers between two paired devices. A playlist carries the name of its cover; the
 * side that lacks the picture asks for it, and gets it in a message of its own.
 */
internal class SyncArtwork(
    private val dao: SyncDao,
    private val store: ArtworkStore,
) {
    suspend fun awaitReady() = store.awaitReady()

    fun has(name: String): Boolean = name in store.names.value

    /** A picked cover goes out under its name once its picture is here; otherwise what the row has. */
    fun outgoing(thumbnail: String?): String? = thumbnail?.let(::pickedName)?.takeIf(::has)?.let { PICKED_SCHEME + it } ?: thumbnail

    /** Covers of playlists here whose picture is not. */
    suspend fun missing(): List<String> = dao.pickedCovers().mapNotNull(::pickedName).distinct().filterNot(::has)

    /** As many of [names] as one message carries, and one at least. */
    suspend fun pictures(names: Collection<String>): Map<String, String> {
        val pictures = linkedMapOf<String, String>()
        var bytes = 0
        for (name in names) {
            if (!isPickedName(name) || !has(name)) continue
            val picture = store.read(name)?.takeIf { it.size <= LARGEST_PICTURE } ?: continue
            if (pictures.isNotEmpty() && bytes + picture.size > PICTURES_PER_MESSAGE) break
            pictures[name] = Base64.encode(picture)
            bytes += picture.size
        }
        return pictures
    }

    /**
     * Stores what the other side sent and returns how many. Only a picture a playlist here is waiting for,
     * and only under the name its own bytes give it: the other side chooses neither a file nor what is in one.
     */
    suspend fun receive(pictures: Map<String, String>): Int {
        if (pictures.isEmpty()) return 0
        val awaited = missing().toSet()
        return pictures.count { (name, text) ->
            val picture = if (name in awaited) decoded(text) else null
            if (picture == null || pickedCoverName(picture) != name) {
                Logger.w(TAG, "a picture was not taken: not asked for, or not what its name says")
                false
            } else {
                store.write(name, picture)
            }
        }
    }

    private fun decoded(text: String): ByteArray? =
        runCatching { Base64.decode(text) }
            .getOrNull()
            ?.takeIf { it.size <= LARGEST_PICTURE && isJpeg(it) }
}
