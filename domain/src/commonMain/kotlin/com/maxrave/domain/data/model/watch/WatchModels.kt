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

package com.maxrave.domain.data.model.watch

import com.maxrave.domain.data.entities.WatchItemKind

/** A device on the other end of the Data Layer: a watch for the phone, the phone for a watch. */
data class WatchPeer(
    val id: String,
    val name: String,
    /** In reach right now. A paired device that is away still counts as a peer. */
    val connected: Boolean,
    val hasApp: Boolean,
)

/** Something from the library to put on the watch. */
data class WatchPick(
    val kind: WatchItemKind,
    val sourceId: String,
    val title: String,
    val subtitle: String? = null,
    val thumbnail: String? = null,
    /** Known already for single songs; everything else is looked up. */
    val tracks: List<String> = emptyList(),
)

/** What the file the user picked turned out to be. */
sealed interface WatchApk {
    /** Copied to [path], and it fits both this phone's version and the watch. */
    data class Ready(
        val path: String,
    ) : WatchApk

    /** SimpMusic for Wear OS, built for another processor. */
    data object WrongAbi : WatchApk

    data class WrongVersion(
        val versionName: String,
    ) : WatchApk

    /** Anything else: the phone app, another app, or a copy we did not sign. */
    data object NotTheWatchApp : WatchApk
}

/** How pairing over Wireless debugging went. */
sealed interface WatchPairing {
    /** Paired. [abi] names the APK this watch takes. */
    data class Paired(
        val abi: String,
    ) : WatchPairing

    data object WrongCode : WatchPairing

    /** No watch on this Wi-Fi is showing a pairing code. */
    data object NotFound : WatchPairing

    /** The code was right, but the watch could not be reached afterwards. */
    data object NoConnection : WatchPairing
}

/** Putting the app on the watch, by either road. */
sealed interface WatchInstall {
    /** 0..1 of the file has reached the watch. */
    data class Sending(
        val progress: Float,
    ) : WatchInstall

    /** The file is there; the watch is installing it. */
    data object Installing : WatchInstall

    data object Done : WatchInstall

    /** [message] is the watch's own answer, in English, when it gave one. */
    data class Failed(
        val message: String?,
    ) : WatchInstall
}
