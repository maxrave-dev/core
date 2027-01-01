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

package com.maxrave.kotlinytmusicscraper.extractor

import kotlin.concurrent.Volatile

/**
 * Which extractor, and which cipher decoder, produced the stream URLs for a video.
 *
 * Deliberately NOT stored on `NewFormatEntity`: a format row is cached and re-read for as long as it
 * is valid, so a persisted source would keep naming the path taken the first time, long after a
 * later play went down a different one. This is about a single extraction, so it lives only as long
 * as the process does.
 *
 * Bounded to the last [MAX_ENTRIES] videos — the only reader is the info sheet for whatever is
 * playing, so there is nothing to gain by remembering further back.
 */
object ExtractSource {
    private const val MAX_ENTRIES = 32

    /**
     * Replaced wholesale rather than mutated, so a reader never observes a half-written map. Writes
     * happen once per extraction and reads once per sheet opening, so the copying costs nothing.
     */
    @Volatile
    private var sources: Map<String, String> = emptyMap()

    fun record(
        videoId: String,
        source: String,
    ) {
        if (videoId.isEmpty()) return
        val updated = LinkedHashMap<String, String>(sources)
        updated.remove(videoId)
        updated[videoId] = source
        while (updated.size > MAX_ENTRIES) {
            updated.remove(updated.keys.firstOrNull() ?: break)
        }
        sources = updated
    }

    fun of(videoId: String): String? = sources[videoId]
}
