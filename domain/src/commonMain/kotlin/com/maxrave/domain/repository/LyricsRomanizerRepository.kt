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

import com.maxrave.domain.data.model.lyrics.RomanizationDictionaryState
import com.maxrave.domain.data.model.lyrics.RomanizationLanguage
import kotlinx.coroutines.flow.StateFlow

/**
 * A Latin-script reading of one lyric line.
 *
 * The romanizers themselves live in the `lyricsService` module, which `composeApp` cannot see —
 * `data` depends on it with `implementation`, so the dependency stops there. That is the layering
 * rule working, not an obstacle to route around: the UI asks for "a reading of this line" and does
 * not learn that kuromoji, pinyin4j or a Hangul decomposition produced it. Same shape as
 * [ListenTogetherRepository], where the UI never sees the wire protocol.
 */
interface LyricsRomanizerRepository {
    /**
     * @return the romanized line, or null when there is nothing to show — the line is already
     *   Latin, its language is not enabled, the platform has no library for it, or the result came
     *   back identical to the input.
     */
    fun romanize(
        line: String,
        enabled: Set<RomanizationLanguage>,
    ): String?

    /**
     * Where the Japanese dictionary pack stands. Platforms that bundle the dictionary (Desktop)
     * are [RomanizationDictionaryState.READY] from the start, so the settings screen never offers
     * them a download.
     */
    val japaneseDictionaryState: StateFlow<RomanizationDictionaryState>

    /**
     * Fetch, verify and install the Japanese dictionary pack, moving [japaneseDictionaryState]
     * through DOWNLOADING to READY or FAILED. A no-op when the pack is already READY; a FAILED
     * state is retried by simply calling this again. Safe to call concurrently — a second caller
     * waits for the running download instead of starting another. The download runs in the
     * repository's own scope, so cancelling the caller only ends its wait.
     *
     * This is the user's explicit request. Code that merely finds Japanese selected calls
     * [ensureJapaneseDictionary] instead.
     *
     * @return the state the download settled on, READY or FAILED — read from the same update that
     *   ended the wait, so a later attempt cannot change what this caller reports.
     */
    suspend fun downloadJapaneseDictionary(): RomanizationDictionaryState

    /**
     * Starts the Japanese dictionary download in the background if the pack is missing, and
     * returns at once. For callers that find Japanese selected but did not just ask for it: the
     * selection survives a reinstall through a restored backup, the pack does not. For a while
     * after a failed attempt — 2 minutes, doubling with each automatic failure in a row up to an
     * hour — calls do nothing, and the first one after that retries; [downloadJapaneseDictionary]
     * retries at once, and when a download it started fails the wait starts over from 2 minutes.
     * The caller decides whether Japanese is selected — this only checks the pack.
     */
    fun ensureJapaneseDictionary()
}
