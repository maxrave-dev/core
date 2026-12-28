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

import com.maxrave.domain.data.model.siri.SiriItem

/**
 * What the user asks of SimpMusic through Siri and Shortcuts, done by the AI tools and behind the same switches. Every
 * function throws a [com.maxrave.domain.data.model.siri.SiriFailure] when it did nothing.
 */
interface SiriRepository {
    /**
     * The one thing [words] mean: a list of the Library's (Replay Mix, Favorite…), an own playlist of that name, else what
     * YouTube Music finds first. Null when it finds nothing.
     */
    suspend fun find(words: String): SiriItem?

    /** What there is to pick from under these words. [kind] is `songs`, `albums` or `artists`. */
    suspend fun search(
        words: String,
        kind: String,
    ): List<SiriItem>

    /** What [id], or a link of YouTube's, stands for. */
    suspend fun item(id: String): SiriItem

    /** The playlists made in SimpMusic, newest first. */
    suspend fun playlists(): List<SiriItem>

    /** Plays [id] in the place of what is playing, and tells the song that plays then. */
    suspend fun play(
        id: String,
        shuffle: Boolean,
        repeat: Boolean,
    ): SiriItem?

    /** Goes on with the queue, the one saved last time if the app has only just been started. */
    suspend fun resume(
        shuffle: Boolean = false,
        repeat: Boolean = false,
    ): SiriItem?

    /** A radio of the song playing now. */
    suspend fun radio(): SiriItem?

    suspend fun pause()

    suspend fun next()

    suspend fun previous()

    /** Stops the music in [minutes], and with 0 no longer does. */
    suspend fun sleep(minutes: Int)

    suspend fun nowPlaying(): SiriItem

    /** Adds the songs of [id] right after this one when [next], otherwise after those the user added before. */
    suspend fun queue(
        id: String,
        next: Boolean,
    )

    /** Likes a song, saves an album or a playlist, follows an artist; or takes that back. */
    suspend fun save(
        id: String,
        saved: Boolean,
    )

    /** Dislikes a song on YouTube. */
    suspend fun dislike(id: String)

    /** Takes back what was said of a song: its dislike on YouTube, or its like here. */
    suspend fun unrate(id: String)

    /** Adds the songs of [id] to an own playlist. False when all of them were there already. */
    suspend fun addToPlaylist(
        playlist: String,
        id: String,
    ): Boolean
}
