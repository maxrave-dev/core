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

import androidx.paging.PagingSource
import androidx.paging.PagingState
import com.maxrave.domain.data.entities.PairSongLocalPlaylist
import com.maxrave.domain.data.entities.SongEntity
import com.maxrave.logger.Logger
import kotlinx.coroutines.CancellationException

private const val PAGE_SIZE = 50

/** Pages through the rows the playlist had at the first page: a song removed or added since moves none of the others. */
internal class LocalPlaylistPagingSource(
    private val readRows: suspend () -> List<PairSongLocalPlaylist>,
    private val readSongs: suspend (videoIds: List<String>) -> List<SongEntity>,
) : PagingSource<Int, Pair<SongEntity, PairSongLocalPlaylist>>() {
    private var rows: List<PairSongLocalPlaylist>? = null

    override fun getRefreshKey(state: PagingState<Int, Pair<SongEntity, PairSongLocalPlaylist>>): Int? = state.anchorPosition

    override suspend fun load(params: LoadParams<Int>): LoadResult<Int, Pair<SongEntity, PairSongLocalPlaylist>> =
        try {
            val all = rows ?: readRows().also { rows = it }
            val key = params.key ?: 0
            // A refresh reads down to the row it was asked at, from the first: the screen moves songs by their place in the list.
            val start = if (params is LoadParams.Refresh) 0 else key
            val end = minOf(key + PAGE_SIZE, all.size)
            val pairs = all.subList(start, end)
            val songs = readSongs(pairs.map { it.songId }).associateBy { it.videoId }
            LoadResult.Page(
                data = pairs.mapNotNull { pair -> songs[pair.songId]?.let { it to pair } },
                prevKey = null,
                nextKey = end.takeIf { it < all.size },
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Logger.e("LocalPlaylistPagingSource", "load: ${e.message}")
            LoadResult.Error(e)
        }
}
