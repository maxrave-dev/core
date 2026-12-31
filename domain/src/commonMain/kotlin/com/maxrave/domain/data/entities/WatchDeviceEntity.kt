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

/** A watch running SimpMusic, as it last described itself to this phone. */
@Entity(tableName = "watch_device")
data class WatchDeviceEntity(
    /** The watch's id in Google's Data Layer. */
    @PrimaryKey val nodeId: String,
    /** What the plays made on it carry as their device. */
    val deviceId: String,
    val name: String,
    val versionName: String,
    /** The APK it takes, "armeabi-v7a" or "arm64-v8a". */
    val abi: String,
    val totalBytes: Long,
    val freeBytes: Long,
    val musicBytes: Long,
    /** Songs downloaded on it, each once however many lists it is in. */
    val songCount: Int,
    /** Songs were coming in when it last said so, rather than waiting for Wi-Fi. */
    val downloading: Boolean,
    /** Epoch milliseconds. */
    val lastSyncAt: Long,
    /** Stars and plays already taken over from it; the watch forgets them once it reads this list. */
    val takenChanges: List<String>,
    /** Why the last update did not install; null when there is nothing to say. */
    val updateError: String?,
) {
    companion object {
        /** [updateError] of a watch that asks its user before an update: the phone installs over Wireless debugging. */
        const val NEEDS_DEBUGGING = "needs-debugging"
    }
}
