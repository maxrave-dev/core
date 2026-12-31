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

package com.maxrave.data.watch

import com.maxrave.data.librarysync.ChangeWire
import com.maxrave.data.librarysync.EventWire
import com.maxrave.data.librarysync.SongRef
import com.maxrave.data.librarysync.SyncRefs
import com.maxrave.domain.data.entities.WatchItemEntity
import com.maxrave.domain.data.entities.WatchItemKind
import com.maxrave.domain.manager.DataStoreManager
import com.maxrave.domain.manager.DataStoreManager.Values.TRUE
import kotlinx.coroutines.flow.first
import kotlinx.serialization.Serializable
import okio.ByteString.Companion.encodeUtf8

/*
 * What the phone and the watch leave for each other. Each side writes its whole state every time and
 * reading one twice changes nothing, so a message lost or a device away for a week needs no repair.
 */

/** When this phone's listening history was last cleared, epoch milliseconds: older plays of the watch's are not taken over. */
internal const val HISTORY_CLEARED_KEY = "watch_history_cleared_at"

@Serializable
internal data class WatchItemWire(
    val key: String,
    val kind: String,
    val sourceId: String,
    val title: String,
    val subtitle: String? = null,
    val thumbnail: String? = null,
    val position: Int,
    val shown: Boolean,
    val download: Boolean,
    val changedAt: Long,
    val tracks: List<String>,
)

@Serializable
internal data class PhoneStateWire(
    val version: String,
    /** [accountKey] of the account signed in on the phone; null when there is none. */
    val account: String? = null,
    /** Local tracking on the phone, which decides whether the watch keeps a history. */
    val tracking: Boolean = false,
    val items: List<WatchItemWire> = emptyList(),
    /** Every song of those [items] that are shown or downloaded. */
    val songs: List<SongRef> = emptyList(),
    /** The ones of [songs] the user has starred. */
    val liked: List<String> = emptyList(),
    /** Changes of the watch's the phone has taken over. */
    val taken: List<String> = emptyList(),
)

@Serializable
internal data class WatchProgressWire(
    val key: String,
    val download: Boolean,
    val changedAt: Long,
    val readyCount: Int,
    val readyBytes: Long,
)

@Serializable
internal data class WatchStateWire(
    val version: String,
    val deviceId: String = "",
    val name: String,
    val abi: String,
    val totalBytes: Long,
    val freeBytes: Long,
    val musicBytes: Long,
    val songCount: Int = 0,
    val downloading: Boolean = false,
    val items: List<WatchProgressWire> = emptyList(),
    /** Stars and plays made on the watch, until the phone lists them in [PhoneStateWire.taken]. */
    val changes: List<ChangeWire> = emptyList(),
    val events: List<EventWire> = emptyList(),
    val refs: SyncRefs = SyncRefs(),
    val updateError: String? = null,
)

internal fun WatchItemEntity.toWire() =
    WatchItemWire(itemKey, kind, sourceId, title, subtitle, thumbnail, position, shown, download, changedAt, tracks)

internal fun WatchItemWire.toEntity() =
    WatchItemEntity(
        itemKey = key,
        kind = kind,
        sourceId = sourceId,
        title = title,
        subtitle = subtitle,
        thumbnail = thumbnail,
        position = position,
        shown = shown,
        download = download,
        changedAt = changedAt,
        tracks = tracks,
        tracksAt = 0,
        readyCount = 0,
        readyBytes = 0,
    )

/** The kind of this row; null for one written by a newer version. */
internal val WatchItemEntity.itemKind: WatchItemKind?
    get() = WatchItemKind.entries.firstOrNull { it.name == kind }

/** Tells one account from another without giving it away. Those of one sign-in share its cookie. */
internal fun accountKeyOf(
    cookie: String,
    pageId: String,
    authUser: Int,
): String = "$cookie|$pageId|$authUser".encodeUtf8().sha256().hex()

/** The one in use on this device; null when signed out. */
internal suspend fun DataStoreManager.accountKey(): String? {
    val cookie = cookie.first()
    if (loggedIn.first() != TRUE || cookie.isEmpty()) return null
    return accountKeyOf(cookie, pageId.first(), authUser.first())
}
