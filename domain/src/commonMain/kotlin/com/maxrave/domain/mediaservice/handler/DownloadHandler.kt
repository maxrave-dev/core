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

package com.maxrave.domain.mediaservice.handler

import kotlinx.coroutines.flow.StateFlow

interface DownloadHandler {
    suspend fun downloadTrack(
        videoId: String,
        title: String,
        thumbnail: String,
    )

    fun removeDownload(videoId: String)

    fun removeAllDownloads()

    /**
     * Pause all on Library › Downloaded: every download not finished stops and is recorded in
     * pending_download as paused; downloads asked for meanwhile wait with them until [resumeAll].
     */
    suspend fun pauseAll()

    /** Starts every paused download again. */
    suspend fun resumeAll()

    /** Asks again for the downloads recorded as failed: those of [videoIds], or every one when it is null. */
    suspend fun retryFailed(videoIds: Set<String>? = null)

    /**
     * Takes the failed downloads of [videoIds] off the list, and what they left unfinished with them. A
     * song whose video alone failed keeps the sound it has and stays downloaded.
     */
    suspend fun cancelFailed(videoIds: Set<String>)

    /**
     * The watch only: downloads asked for wait until this is true, so none goes through the phone's
     * Bluetooth. Switched off, it returns once nothing is running any more. Everywhere else downloads
     * run as they are asked for.
     */
    suspend fun setDownloadsAllowed(allowed: Boolean) {}

    val downloads: StateFlow<Map<String, Pair<Download?, Download?>>>

    val downloadTask: StateFlow<Map<String, Int>>

    /**
     * Copy from Media3
     */
    companion object State {
        const val STATE_QUEUED: Int = 0

        /** The download is stopped for a specified [.stopReason].  */
        const val STATE_STOPPED: Int = 1

        /** The download is currently started.  */
        const val STATE_DOWNLOADING: Int = 2

        /** The download completed.  */
        const val STATE_COMPLETED: Int = 3

        /** The download failed.  */
        const val STATE_FAILED: Int = 4

        /** The download is being removed.  */
        const val STATE_REMOVING: Int = 5

        /** The download will restart after all downloaded data is removed.  */
        const val STATE_RESTARTING: Int = 7
    }

    data class Download(
        val state: Int,
    )
}