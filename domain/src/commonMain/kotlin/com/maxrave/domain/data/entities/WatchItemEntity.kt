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

package com.maxrave.domain.data.entities

import androidx.room.Entity
import androidx.room.PrimaryKey

/**
 * One thing from the library the user wants on the watch, in [position] order. The phone and the watch
 * each keep this table: the phone decides what is in it, the watch says how much of it has arrived.
 */
@Entity(tableName = "watch_item")
data class WatchItemEntity(
    /** The [kind]'s name, followed by ":[sourceId]" for the kinds there can be several of. */
    @PrimaryKey val itemKey: String,
    /** One of [WatchItemKind]'s names. */
    val kind: String,
    /** Playlist or album id; for [WatchItemKind.SMART] how many songs to keep. */
    val sourceId: String,
    val title: String,
    /** An album's artist; null where the number of songs says enough. */
    val subtitle: String?,
    val thumbnail: String?,
    val position: Int,
    /** Listed in the watch's Library. */
    val shown: Boolean,
    /** Kept on the watch, playable without internet. */
    val download: Boolean,
    /** When [download] last changed, on either device: the newer change wins. Epoch milliseconds. */
    val changedAt: Long,
    /** Its songs, in order. */
    val tracks: List<String>,
    /** When [tracks] was last looked up, epoch milliseconds. Phone only. */
    val tracksAt: Long,
    /** How many of [tracks] are on the watch, and their size. */
    val readyCount: Int,
    val readyBytes: Long,
)

/**
 * The row the watch keeps for this one, which the phone sent. [local] is the one it has: its progress
 * stays, and so does a download switched on or off on the watch after the phone last changed it.
 */
fun WatchItemEntity.keeping(local: WatchItemEntity?): WatchItemEntity {
    if (local == null) return this
    val mine = local.changedAt > changedAt
    return copy(
        download = if (mine) local.download else download,
        changedAt = if (mine) local.changedAt else changedAt,
        readyCount = local.readyCount,
        readyBytes = local.readyBytes,
    )
}

enum class WatchItemKind {
    FAVORITES,
    LOCAL,
    YOUTUBE,
    ALBUM,

    /** Single songs the user picked, all in one item. */
    SONGS,

    /** The songs played most, chosen again every day. */
    SMART,
}

/** Its row's key: there is one Favorites, one set of single songs and one set of most played songs. */
fun watchItemKey(
    kind: WatchItemKind,
    sourceId: String,
): String =
    when (kind) {
        WatchItemKind.FAVORITES, WatchItemKind.SONGS, WatchItemKind.SMART -> kind.name
        WatchItemKind.LOCAL, WatchItemKind.YOUTUBE, WatchItemKind.ALBUM -> "${kind.name}:$sourceId"
    }
