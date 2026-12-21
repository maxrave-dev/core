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

import com.maxrave.domain.data.model.importdata.ImportResult
import kotlinx.coroutines.flow.Flow

/**
 * Writes a file produced by the SimpMusic web converter into the local database.
 *
 * Two kinds of file come from the web. A converted export or backup already carries a YouTube Music
 * videoId per track, so it is parsed and written with no network work. A file made from a Spotify or
 * Apple Music link carries the source's track ids instead, so each track is first searched on
 * YouTube Music ([ImportProgress.Matching]); tracks that cannot be found are left out.
 */
interface ImportRepository {
    /**
     * @param json the whole file, already read into memory. Bounded by the converter's 10,000
     * song / 500 playlist caps.
     * @param invalidFileMessage what to report when the file cannot be parsed or carries no data.
     * Passed in rather than built here because string resources live in the app module — the same
     * shape as [LocalPlaylistRepository.addTrackToLocalPlaylist].
     */
    fun import(
        json: String,
        invalidFileMessage: String,
    ): Flow<ImportProgress>
}

/**
 * Progress of one import.
 *
 * [com.maxrave.domain.utils.LocalResource.Loading] carries no payload, so it cannot say "X of Y
 * songs"; this is the smallest type that can, and it keeps the same success/error shape the rest of
 * the app already collects.
 */
sealed interface ImportProgress {
    /** Reading and parsing the file. No counts are known yet. */
    data object Preparing : ImportProgress

    /**
     * [processed] of [total] tracks of a link file searched on YouTube Music. Nothing is written
     * until every track has been searched, so cancelling here leaves the library untouched.
     */
    data class Matching(
        val processed: Int,
        val total: Int,
    ) : ImportProgress

    /** [processed] of [total] songs written. Emitted once per batch, not once per song. */
    data class Importing(
        val processed: Int,
        val total: Int,
    ) : ImportProgress

    data class Success(
        val result: ImportResult,
    ) : ImportProgress

    data class Error(
        val message: String,
    ) : ImportProgress
}
