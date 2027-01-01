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

package com.maxrave.domain.manager

import com.maxrave.domain.data.model.watch.WatchApk
import com.maxrave.domain.data.model.watch.WatchInstall
import com.maxrave.domain.data.model.watch.WatchPairing
import com.maxrave.domain.data.model.watch.WatchPeer
import kotlinx.coroutines.flow.Flow

/*
 * The road between the phone app and the Wear OS app: Google's Data Layer, which only delivers between
 * apps of the same package and signature. The :watchLink module implements these; builds without it
 * (FOSS, vivo, Desktop, iOS) bind nothing, and everything about the watch stays hidden there.
 */

interface WatchTransport {
    /** The devices paired with this one. Emits again whenever one comes, goes, or gets the app. */
    val peers: Flow<List<WatchPeer>>

    /**
     * Leaves [payload] at [path] for the other side, which gets it at once or when it is back in reach.
     * Only the last one is kept, and the same payload again is not sent.
     */
    suspend fun publish(
        path: String,
        payload: String,
    )

    /** What the other side last left at [path]. */
    suspend fun latest(path: String): String?

    /** For the moment only, to [nodeId] alone, or to whoever is in reach. False when nobody was. */
    suspend fun send(
        path: String,
        payload: String = "",
        nodeId: String? = null,
    ): Boolean
}

/** Takes what arrives over [WatchTransport]. The phone and the watch each bind their own. */
interface WatchInbox {
    suspend fun received(
        nodeId: String,
        path: String,
        payload: String,
    )
}

/** The phone's side of installing: over Wireless debugging the first time, over the Data Layer afterwards. */
interface WatchInstaller {
    /** Pairs with the watch showing a pairing code on this Wi-Fi. */
    suspend fun pair(code: String): WatchPairing

    /** The APK taken by the watch paired last, while it is still waiting for the app. Null when there is none. */
    suspend fun pairedAbi(): String?

    /** Reads the file the user picked at [uri], and keeps a copy when it can go on a watch that takes [abi]. */
    suspend fun check(
        uri: String,
        abi: String,
    ): WatchApk

    /** Installs [path] on the watch paired last. */
    fun install(path: String): Flow<WatchInstall>

    /** Hands [path] to the watch app on [nodeId], which installs it itself. Ends once the file is there. */
    fun update(
        nodeId: String,
        path: String,
    ): Flow<WatchInstall>
}

/** What only the watch app knows and does. Bound in :wearApp alone. */
interface WatchHost {
    val name: String

    /** The APK this watch takes. */
    val abi: String

    fun totalBytes(): Long

    fun freeBytes(): Long

    /** Asks for a download pass as soon as there is a network. */
    fun scheduleDownloads()

    /** Ends the pass that runs, and the ones asked for. */
    fun stopDownloads()
}

object WatchPaths {
    /** Data items: each side's whole state, replaced every time. */
    const val PHONE_STATE = "/simpmusic/phone"
    const val WATCH_STATE = "/simpmusic/watch"

    /** Messages. The account never becomes a data item, since those stay in Google Play services' storage. */
    const val HELLO = "/simpmusic/hello"
    const val ACCOUNT_REQUEST = "/simpmusic/account/request"
    const val ACCOUNT = "/simpmusic/account"

    /** A channel carrying the update file. */
    const val UPDATE = "/simpmusic/update"
}
