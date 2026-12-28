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

package com.maxrave.data.paging

import androidx.paging.PagingSource.LoadParams
import androidx.paging.PagingSource.LoadResult
import com.maxrave.domain.data.entities.PairSongLocalPlaylist
import com.maxrave.domain.data.entities.SongEntity
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.LocalDateTime
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs

class LocalPlaylistPagingSourceTest {
    // Imported from a file: every song was added at the same moment.
    private val importedAt = LocalDateTime(2026, 12, 28, 0, 0)
    private var stored =
        List(120) { PairSongLocalPlaylist(id = it, playlistId = 1L, songId = "song-$it", position = it, inPlaylist = importedAt) }

    private fun source() = LocalPlaylistPagingSource(readRows = { stored }, readSongs = { ids -> ids.map(::song) })

    private fun song(id: String) =
        SongEntity(
            videoId = id,
            duration = "3:00",
            durationSeconds = 180,
            isAvailable = true,
            isExplicit = false,
            likeStatus = "INDIFFERENT",
            title = id,
            videoType = "",
            category = null,
            resultType = null,
        )

    private suspend fun LocalPlaylistPagingSource.page(params: LoadParams<Int>) =
        assertIs<LoadResult.Page<Int, Pair<SongEntity, PairSongLocalPlaylist>>>(load(params))

    @Test
    fun readsEverySongWhateverIsRemovedMeanwhile() =
        runBlocking {
            val source = source()
            val first = source.page(LoadParams.Refresh(null, 100, false))
            stored = stored.drop(1)
            val read = first.data.toMutableList()
            var next = first.nextKey
            while (next != null) {
                val page = source.page(LoadParams.Append(next, 100, false))
                read += page.data
                next = page.nextKey
            }
            assertEquals(List(120) { it }, read.map { it.second.id })
        }

    @Test
    fun refreshKeepsEverySongAboveTheOneItWasAskedAt() =
        runBlocking {
            val page = source().page(LoadParams.Refresh(60, 100, false))
            assertEquals(List(110) { it }, page.data.map { it.second.id })
            assertEquals(110, page.nextKey)
        }

    @Test
    fun anEmptyPlaylistEndsAtOnce() =
        runBlocking {
            stored = emptyList()
            val page = source().page(LoadParams.Refresh(null, 100, false))
            assertEquals(0, page.data.size)
            assertEquals(null, page.nextKey)
        }
}
