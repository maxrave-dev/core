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

package com.maxrave.data.aitools

import com.maxrave.common.Config
import com.maxrave.domain.data.entities.PairSongLocalPlaylist
import com.maxrave.domain.data.model.aitools.AiLibraryList
import com.maxrave.domain.data.model.aitools.AiToolAccess
import com.maxrave.domain.data.model.browse.album.Track
import com.maxrave.domain.data.model.browse.artist.ArtistBrowse
import com.maxrave.domain.data.model.browse.playlist.PlaylistBrowse
import com.maxrave.domain.data.model.podcast.PodcastBrowse
import com.maxrave.domain.data.model.searchResult.songs.Artist
import com.maxrave.domain.repository.AlbumRepository
import com.maxrave.domain.repository.AnalyticsRepository
import com.maxrave.domain.repository.ArtistRepository
import com.maxrave.domain.repository.LocalPlaylistRepository
import com.maxrave.domain.repository.PlaylistRepository
import com.maxrave.domain.repository.PodcastRepository
import com.maxrave.domain.repository.SongRepository
import com.maxrave.domain.repository.StreamRepository
import com.maxrave.domain.utils.FilterState
import com.maxrave.domain.utils.Resource
import com.maxrave.domain.utils.isRadioPlaylistId
import com.maxrave.domain.utils.loadReplayMixSongs
import com.maxrave.domain.utils.toTrack
import com.maxrave.ktorext.network.AppNetwork
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit

private const val TRACKS_KEPT = 500
internal const val LOOKUPS_AT_ONCE = 4
private val HISTORY_LISTS = setOf(AiLibraryList.MOST_PLAYED, AiLibraryList.REPLAY_MIX)
internal const val VIEWS = "%1\$s views"

/** How the list of an album's songs begins, which is what its share link names. */
private const val ALBUM_LIST = "OLAK5uy_"

/** What a podcast's page has before the id of its list. */
private const val PODCAST_PAGE = "MPSP"

/** A list as its page shows it. [total] is null where there is none to tell: a radio goes on. */
internal class Listed(
    val title: String,
    val by: String?,
    val total: Int?,
    val tracks: List<Track>,
    val continuation: String? = null,
)

internal const val DOWNLOADED_ONLY = "Downloaded music only is on in SimpMusic, so nothing can be looked up online"
internal const val NO_ANSWER = "YouTube Music did not give an answer. It may not have this, or there is no network"

internal fun unreachable(): Nothing = fail(if (AppNetwork.current.offlineOnly) DOWNLOADED_ONLY else NO_ANSWER)

internal fun <T> Resource<T>?.found(): T = this?.data?.takeIf { this is Resource.Success } ?: unreachable()

/** Looks things up as their pages do, the stored copy included, but leaves no trace: no row, nothing "recently opened". */
internal class Catalog(
    private val songs: SongRepository,
    private val streams: StreamRepository,
    private val albums: AlbumRepository,
    private val playlists: PlaylistRepository,
    private val localPlaylists: LocalPlaylistRepository,
    private val podcasts: PodcastRepository,
    private val artists: ArtistRepository,
    private val analytics: AnalyticsRepository,
) {
    /** The tracks told of last, as search and the lists give them: a song never played has no row. */
    private val toldTracks = MutableStateFlow<Map<String, Track>>(emptyMap())

    /** Playlists a search or an artist's page has shown since the app started, so anyone may open them. */
    private val toldPlaylists = MutableStateFlow<Set<String>>(emptySet())

    fun tell(tracks: List<Track>) {
        val news = tracks.associateBy { it.videoId }
        toldTracks.update { old ->
            val all = (old - news.keys) + news
            if (all.size <= TRACKS_KEPT) all else all.entries.drop(all.size - TRACKS_KEPT).associate { it.toPair() }
        }
    }

    /** The account's own mixes (`RDTM…`) stay its own, wherever they turn up. */
    fun tellPlaylists(ids: List<String>) {
        toldPlaylists.update { it + ids.filterNot { id -> id.startsWith("RDTM") } }
    }

    /**
     * Asks for the library where [id] is not public: an own playlist, or one nobody was told of. What is played most says what
     * was listened to, so those lists need the history too.
     */
    suspend fun admit(call: ToolCall, id: AiItemId) {
        val public =
            when (id.kind) {
                AiItemId.Kind.MY_PLAYLIST, AiItemId.Kind.LIBRARY -> false
                AiItemId.Kind.PLAYLIST -> id.value in toldPlaylists.value
                else -> true
            }
        if (!public) call.need(AiToolAccess.LIBRARY)
        if (id.kind == AiItemId.Kind.LIBRARY && libraryList(id) in HISTORY_LISTS) call.need(AiToolAccess.HISTORY)
    }

    /**
     * What [id] is kept under here. A share link names an album by the list of its songs, and a podcast by one that looks
     * like any playlist.
     */
    suspend fun settled(call: ToolCall, id: AiItemId): AiItemId {
        if (id.kind != AiItemId.Kind.PLAYLIST) return id
        if (id.value.startsWith(ALBUM_LIST)) {
            // Each of its songs names its album, and one of them could name the single it came out on first.
            val album =
                albums.getAlbumByPlaylist(id.value)?.browseId
                    ?: playlistPage(id.value).found().first.tracks.mapNotNull { it.album?.id }.groupingBy { it }.eachCount().maxByOrNull { it.value }?.key
            return album?.let(AiItemId.Kind.ALBUM::of) ?: fail("There is no such album")
        }
        val podcast = AiItemId.Kind.PODCAST.of(PODCAST_PAGE + id.value) ?: return id
        // Its row is there because the user has opened it, which is the library's to tell.
        return if (podcasts.getPodcast(podcast.value).firstOrNull() != null && call.sees(AiToolAccess.LIBRARY)) podcast else id
    }

    /** The songs [ids] in their order; null for one that leads nowhere. */
    suspend fun tracks(ids: List<String>): List<Track?> {
        val told = toldTracks.value
        val rows = songs.getSongsByListVideoId(ids.filterNot(told::containsKey)).first().associateBy { it.videoId }
        val limit = Semaphore(LOOKUPS_AT_ONCE)
        return coroutineScope {
            ids.map { id ->
                async {
                    told[id] ?: rows[id]?.toTrack() ?: limit.withPermit {
                        if (AppNetwork.current.offlineOnly) null else streams.getFullMetadata(id).firstOrNull()?.data
                    }
                }
            }.awaitAll()
        }
    }

    suspend fun album(id: String): Listed {
        val page = albums.getAlbumData(id).firstOrNull()?.takeIf { it is Resource.Success }?.data
        if (page != null) return Listed(page.title, page.artists.joinToString { it.name }, page.trackCount, page.tracks)
        val stored = albums.getAlbum(id).firstOrNull() ?: unreachable()
        return Listed(stored.title, stored.artistName.orEmpty().joinToString(), stored.trackCount, stored(stored.tracks))
    }

    suspend fun playlistPage(id: String): Resource<Pair<PlaylistBrowse, String?>>? =
        if (id.isRadioPlaylistId()) {
            playlists.getRadio(id, defaultDescription = "", radioString = "Radio", viewString = VIEWS).firstOrNull()
        } else {
            playlists.getPlaylistData(id, VIEWS).firstOrNull()
        }

    suspend fun playlist(id: String): Listed {
        val isRadio = id.isRadioPlaylistId()
        playlistPage(id)?.takeIf { it is Resource.Success }?.data?.let { (page, continuation) ->
            return Listed(page.title, page.author.name, page.trackCount.takeUnless { isRadio }, page.tracks, continuation)
        }
        val stored = (if (isRadio) null else playlists.getPlaylist(id).firstOrNull()) ?: unreachable()
        return Listed(stored.title, stored.author, stored.trackCount, stored(stored.tracks))
    }

    /** [list] with the pages after it, until there are [limit] songs. */
    suspend fun upTo(limit: Int, id: String, list: Listed): Listed {
        var tracks = list.tracks
        var next = list.continuation
        while (tracks.size < limit && !next.isNullOrEmpty()) {
            val page = songs.getContinueTrack(id, next, fromPlaylist = true).firstOrNull()
            val more = page?.first.orEmpty()
            tracks = tracks + more
            next = page?.second.takeIf { more.isNotEmpty() }
        }
        return Listed(list.title, list.by, list.total, tracks, next)
    }

    suspend fun podcast(id: String): Listed {
        val page = podcasts.getPodcastData(id).firstOrNull()?.takeIf { it is Resource.Success }?.data
        if (page != null) {
            // toSongEntity takes the last picture of the list, which must then have one.
            val episodes = page.listEpisode.map { it.toTrack().copy(thumbnails = it.thumbnail.ifEmpty { null }) }
            return Listed(page.title, page.author.name, episodes.size, episodes)
        }
        val stored = podcasts.getPodcastWithEpisodes(id).firstOrNull() ?: unreachable()
        val episodes =
            stored.episodes.map {
                PodcastBrowse
                    .EpisodeItem(it.title, Artist(it.authorId, it.authorName), it.description, emptyList(), it.createdDay, it.durationString, it.videoId)
                    .toTrack()
                    .copy(thumbnails = null)
            }
        return Listed(stored.podcast.title, stored.podcast.authorName, episodes.size, episodes)
    }

    suspend fun artist(id: String): ArtistBrowse = artists.getArtistData(id).firstOrNull().found()

    suspend fun myPlaylist(id: Long) =
        localPlaylists.getAllLocalPlaylists().first().find { it.id == id } ?: fail("There is no playlist my_playlist:$id")

    /** The rows of an own playlist in its order, one for each copy of a song. */
    suspend fun myRows(id: Long): List<PairSongLocalPlaylist> = localPlaylists.getPlaylistRows(id)

    /** The songs in [rows], each with the id of its row. */
    suspend fun songsIn(rows: List<PairSongLocalPlaylist>): List<Pair<Int, Track>> {
        val found = songs.getSongsByListVideoId(rows.map { it.songId }.distinct()).first().associateBy { it.videoId }
        return rows.mapNotNull { row -> found[row.songId]?.let { row.id to it.toTrack() } }
    }

    suspend fun songsOf(playlist: Long, order: FilterState): List<Track> = localPlaylists.getFullPlaylistTracks(playlist, order).map { it.toTrack() }

    fun libraryList(id: AiItemId): AiLibraryList = AiLibraryList.entries.first { it.word == id.value }

    /** In the order of its page. */
    suspend fun songsOf(list: AiLibraryList): List<Track> =
        when (list) {
            AiLibraryList.LIKED_SONGS -> songs.getLikedSongs().first().sortedByDescending { it.favoriteAt ?: Config.REMOVED_SONG_DATE_TIME }
            AiLibraryList.DOWNLOADED_SONGS -> songs.getDownloadedSongs().first().orEmpty().sortedByDescending { it.downloadedAt ?: Config.REMOVED_SONG_DATE_TIME }
            AiLibraryList.MOST_PLAYED -> songs.getMostPlayedSongs().first().sortedByDescending { it.totalPlayTime }
            AiLibraryList.REPLAY_MIX -> loadReplayMixSongs(analytics, songs)
        }.map { it.toTrack() }

    private suspend fun stored(ids: List<String>?): List<Track> = songs.getSongsByListVideoId(ids.orEmpty()).first().map { it.toTrack() }
}
