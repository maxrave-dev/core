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

package com.maxrave.domain.repository

import com.maxrave.domain.data.entities.SongEntity
import com.maxrave.domain.data.entities.WatchDeviceEntity
import com.maxrave.domain.data.entities.WatchItemEntity
import com.maxrave.domain.data.model.watch.WatchPeer
import com.maxrave.domain.data.model.watch.WatchPick
import kotlinx.coroutines.flow.Flow

/** The phone's side of the Wear OS app: what goes on the watch, and what comes back from it. */
interface WatchRepository {
    /** False in builds that cannot talk to a watch, where nothing about it is shown. */
    val available: Boolean

    /** The watch that synced last; null until the watch app has reported once. */
    val watch: Flow<WatchDeviceEntity?>

    /** Watches paired with this phone, with or without the app. */
    val peers: Flow<List<WatchPeer>>

    val items: Flow<List<WatchItemEntity>>

    /** Downloads [picks] to the watch, and lists them in its Library. */
    suspend fun add(picks: List<WatchPick>)

    /** Lists [pick] in the watch's Library, or takes it out. Its download, if any, stays. */
    suspend fun setShown(
        pick: WatchPick,
        shown: Boolean,
    )

    suspend fun setDownload(
        itemKey: String,
        download: Boolean,
    )

    suspend fun setOrder(itemKeys: List<String>)

    /** Keeps the [count] songs played most on the watch; [enabled] false takes them off again. */
    suspend fun setSmartDownloads(
        enabled: Boolean,
        count: Int,
    )

    /** Looks the lists up again and sends them. Does nothing until there is a watch to send to. */
    suspend fun sync()

    suspend fun clearUpdateError(nodeId: String)

    companion object {
        /** An average song in what the watch downloads, AAC at about 129 kbps. For estimates only. */
        const val BYTES_PER_SONG = 3_400_000L

        val SMART_COUNTS = listOf(25, 50, 100)
    }
}

/** The watch's side: the same list, the songs behind it, and the downloads. */
interface WatchLibraryRepository {
    /** Everything on the phone's list, in its order. */
    val items: Flow<List<WatchItemEntity>>

    /** The phone runs a newer version. Until this app is updated, everything in it stands still. */
    val locked: Flow<Boolean>

    /** Stars and plays the phone has not taken yet. */
    val pendingChanges: Flow<Int>

    /** An item's songs in order, each with whether it is on this watch. */
    fun songs(itemKey: String): Flow<List<SongEntity>>

    /** Every song on this watch, item by item. */
    fun downloadedSongs(): Flow<List<SongEntity>>

    /** On the first start, chooses the settings a watch plays with. They have no page of their own there. */
    suspend fun setUp()

    /** The app was opened: reads what the phone last left and asks it for news. */
    suspend fun refresh()

    /** Tells the phone what is here. */
    suspend fun publish()

    suspend fun setDownload(
        itemKey: String,
        download: Boolean,
    )

    suspend fun removeAllDownloads()

    /** Removes what no item wants any more. Needs no network. */
    suspend fun cleanDownloads()

    /** True while a song an item wants is missing. */
    suspend fun hasMissingDownloads(): Boolean

    /** Downloads everything missing, reporting to the phone on the way. True once nothing is missing. */
    suspend fun downloadMissing(): Boolean

    suspend fun setUpdateError(error: String?)
}
