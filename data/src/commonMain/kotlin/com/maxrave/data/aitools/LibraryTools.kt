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
import com.maxrave.common.searchKey
import com.maxrave.data.library.LibraryEdits
import com.maxrave.data.library.PlaylistEdit
import com.maxrave.data.library.PlaylistWords
import com.maxrave.data.library.remember
import com.maxrave.data.library.toEpisodeEntity
import com.maxrave.data.library.toPodcastsEntity
import com.maxrave.domain.data.entities.AlbumEntity
import com.maxrave.domain.data.entities.ArtistEntity
import com.maxrave.domain.data.entities.LocalPlaylistEntity
import com.maxrave.domain.data.entities.PairSongLocalPlaylist
import com.maxrave.domain.data.entities.PlaylistEntity
import com.maxrave.domain.data.entities.PodcastsEntity
import com.maxrave.domain.data.entities.SongEntity
import com.maxrave.domain.data.model.aitools.AiLibraryList
import com.maxrave.domain.data.model.aitools.AiPreviewKind
import com.maxrave.domain.data.model.aitools.AiToolAccess
import com.maxrave.domain.data.model.aitools.AiToolChange
import com.maxrave.domain.data.model.browse.album.Track
import com.maxrave.domain.data.model.searchResult.playlists.PlaylistsResult
import com.maxrave.domain.data.model.searchResult.songs.Thumbnail
import com.maxrave.domain.data.type.RecentlyType
import com.maxrave.domain.manager.DataStoreManager
import com.maxrave.domain.repository.AlbumRepository
import com.maxrave.domain.repository.ArtistRepository
import com.maxrave.domain.repository.CommonRepository
import com.maxrave.domain.repository.LocalPlaylistRepository
import com.maxrave.domain.repository.PlaylistRepository
import com.maxrave.domain.repository.PodcastRepository
import com.maxrave.domain.repository.SongRepository
import com.maxrave.domain.utils.LocalResource
import com.maxrave.domain.utils.toAlbumEntity
import com.maxrave.domain.utils.toPlaylistEntity
import com.maxrave.domain.utils.toTrack
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.flow.lastOrNull
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** How long an answer waits for a long change, and a change for the one before it. */
private const val ANSWER_LIMIT_MS = 5_000L
private const val AGENT_LIMIT_MS = 60_000L
private const val SONGS_AT_ONCE = 100
private const val RECENT = 30
private const val STILL_BUSY = "SimpMusic is still changing a playlist. Try again in a moment"
private const val OTHER_NAME = "The name does not fit, so nothing was deleted"
private const val PLAYLIST_CHANGED = "The playlist has changed. Open it again for the rows it has now"

private val LIBRARY_KINDS =
    listOf(
        "liked_songs", "my_playlists", "saved_playlists", "youtube_playlists", "saved_albums", "artists", "podcasts", "downloaded_songs", "most_played", "replay_mix", "recent",
    )
private val LISTS = AiLibraryList.entries.map { it.word }
private val PLAYLIST_EDITS = listOf("create", "add", "remove", "rename", "move", "order", "delete")
private val ORDERS = listOf("title", "artist", "album", "length", "newest", "oldest", "shuffle")

/** Every row has to be named, which an AI cannot be asked to do for a list without an end. */
private const val ROWS_TO_ORDER = 200

/** The window says what happened in its own words, so the repositories need none. */
private val NO_WORDS = PlaylistWords("", "", "")

/** The user's library: what is in it, and changing it. */
internal class LibraryTools(
    private val catalog: Catalog,
    private val turn: Turn,
    private val edits: LibraryEdits,
    private val songs: SongRepository,
    private val albums: AlbumRepository,
    private val artists: ArtistRepository,
    private val playlists: PlaylistRepository,
    private val localPlaylists: LocalPlaylistRepository,
    private val podcasts: PodcastRepository,
    private val common: CommonRepository,
    private val dataStore: DataStoreManager,
    /** Told the playlist whose songs are not the same any more, or not in the same order. */
    private val reordered: (Long) -> Unit,
) {
    val tools =
        listOf(
            ToolEntry(
                aiTool(
                    "library",
                    "See the library",
                    "List what the user has: liked songs, playlists, albums, followed artists, podcasts, downloads. Newest first.",
                    AiToolAccess.LIBRARY,
                    readOnly = true,
                    takes =
                        mapOf(
                            "kind" to
                                takesWord(
                                    LIBRARY_KINDS,
                                    "What to list. my_playlists are made in SimpMusic and can be changed with edit_playlist, " +
                                        "youtube_playlists are the account's, most_played is what was played most of all, replay_mix what was played most lately, " +
                                        "recent is what was played, opened or added last",
                                ),
                            "query" to takesText("Only what has all these words in its title, artist or album"),
                            "offset" to takesWhole(0..100_000, "How many to pass over. 0 when left out"),
                            "limit" to takesWhole(1..100, "How many at most. 50 when left out"),
                        ),
                    required = listOf("kind"),
                ),
                ::library,
            ),
            ToolEntry(
                aiTool(
                    "save_item",
                    "Like, save or follow",
                    "Like a song, save an album, playlist or podcast, follow an artist, or take that back.",
                    AiToolAccess.SAVE,
                    readOnly = false,
                    takes =
                        mapOf(
                            "id" to takesText("A song:, album:, artist:, playlist: or podcast: id"),
                            "saved" to takesFlag("true to like, save or follow, false to take it back"),
                        ),
                    required = listOf("id", "saved"),
                ),
                ::save,
            ),
            ToolEntry(
                aiTool(
                    "edit_playlist",
                    "Change a playlist",
                    "Make a playlist in SimpMusic, rename or delete it, add, remove and move its songs, or put them all in a new order. " +
                        "Rows come from open_item. SimpMusic shows the user each change before it is made: they can say no, give a new playlist " +
                        "another name, or leave songs out, which the answer tells.",
                    AiToolAccess.PLAYLISTS,
                    readOnly = false,
                    destructive = true,
                    takes =
                        mapOf(
                            "action" to takesWord(PLAYLIST_EDITS, "What to do"),
                            "id" to takesText("The my_playlist: id. Not for create"),
                            "name" to takesText("create, rename: the name. delete: the name it has now, to the letter, so that no other one is deleted"),
                            "ids" to takesTexts(SONGS_AT_ONCE, "create, add: song: ids"),
                            "rows" to
                                takesTexts(
                                    ROWS_TO_ORDER,
                                    "remove: the rows to take out, $SONGS_AT_ONCE at most. order: every row of the playlist once, in the new order",
                                ),
                            "by" to takesWord(ORDERS, "order: what to sort by, in the place of rows, for a playlist of any length. newest and oldest go by when a song was added"),
                            "row" to takesText("move: the row to move"),
                            "after_row" to takesText("move: the row it goes after. To the top when left out"),
                        ),
                    required = listOf("action"),
                ),
                ::editPlaylist,
            ),
        )

    private suspend fun library(call: ToolCall): JsonObject {
        val kind = call.arguments.word("kind", LIBRARY_KINDS).required("kind")
        val words = call.arguments.text("query", 200)?.let(::searchKey)?.split(' ')?.filter { it.isNotEmpty() }.orEmpty()
        val offset = call.arguments.whole("offset", 0..100_000) ?: 0
        val limit = call.arguments.whole("limit", 1..100) ?: 50

        fun <T> page(rows: List<T>, toJson: (T) -> JsonObject): JsonObject {
            val all = if (words.isEmpty()) rows else rows.filter { row -> toJson(row).toWords().let { text -> words.all { it in text } } }
            val items = all.drop(offset).take(limit).map(toJson)
            return itemsJson(items, more = all.size > offset + limit) { put("total", all.size) }
        }
        return when (kind) {
            in LISTS -> {
                val id = AiItemId(AiItemId.Kind.LIBRARY, kind)
                catalog.admit(call, id)
                page(catalog.songsOf(catalog.libraryList(id))) { it.toJson() }
            }
            "my_playlists" ->
                page(localPlaylists.getAllLocalPlaylists().first().sortedByDescending { it.inLibrary }) { playlist ->
                    itemJson(AiItemId.Kind.MY_PLAYLIST, playlist.id.toString(), playlist.title) { put("total", playlist.tracks.orEmpty().size) }
                }
            "saved_playlists" ->
                page(playlists.getLikedPlaylists().first().sortedByDescending { it.favoriteAt ?: LONG_AGO }) {
                    itemJson(AiItemId.Kind.PLAYLIST, it.id, it.title, it.author)
                }
            "youtube_playlists" -> page(youTubePlaylists()) { itemJson(AiItemId.Kind.PLAYLIST, it.browseId, it.title, it.author) }
            "saved_albums" ->
                page(albums.getLikedAlbums().first().sortedByDescending { it.favoriteAt ?: LONG_AGO }) {
                    itemJson(AiItemId.Kind.ALBUM, it.browseId, it.title, it.artistName.orEmpty().joinToString())
                }
            "artists" ->
                page(artists.getFollowedArtists().first().sortedByDescending { it.followedAt ?: LONG_AGO }) {
                    itemJson(AiItemId.Kind.ARTIST, it.channelId, it.name)
                }
            "recent" -> {
                // A song that plays goes to the top of it.
                call.need(AiToolAccess.HISTORY)
                page(recent(), ::recentJson)
            }
            else ->
                page(podcasts.getFavoritePodcasts().first().sortedByDescending { it.favoriteTime ?: LONG_AGO }) {
                    itemJson(AiItemId.Kind.PODCAST, it.podcastId, it.title, it.authorName)
                }
        }
    }

    /** What a tool tells of a row by which it can be found. */
    private fun JsonObject.toWords() = searchKey(listOf("title", "name", "by", "album", "artists").mapNotNull { get(it) }.joinToString(" "))

    /** As the library page shows them: newest first, and without the songs that are only kept for a list. */
    private suspend fun recent(): List<RecentlyType> =
        common.getAllRecentData().first().filterNot { it is SongEntity && it.inLibrary == LONG_AGO }.asReversed().take(RECENT)

    private fun recentJson(row: RecentlyType): JsonObject =
        when (row) {
            is SongEntity -> row.toTrack().toJson()
            is AlbumEntity -> itemJson(AiItemId.Kind.ALBUM, row.browseId, row.title, row.artistName.orEmpty().joinToString())
            is ArtistEntity -> itemJson(AiItemId.Kind.ARTIST, row.channelId, row.name)
            is PodcastsEntity -> itemJson(AiItemId.Kind.PODCAST, row.podcastId, row.title, row.authorName)
            is PlaylistEntity -> itemJson(AiItemId.Kind.PLAYLIST, row.id, row.title, row.author)
            else -> JsonObject(emptyMap())
        }

    private suspend fun youTubePlaylists(): List<PlaylistsResult> {
        if (dataStore.loggedIn.first() != DataStoreManager.TRUE) fail("The user is not signed in to YouTube in SimpMusic")
        // Read to its end: the repository keeps its own copy only after it has given the answer.
        return playlists.getLibraryPlaylist().lastOrNull() ?: unreachable()
    }

    private suspend fun save(call: ToolCall): JsonObject {
        val id = catalog.settled(call, call.arguments.id("id").required("id"))
        val saved = call.arguments.flag("saved").required("saved")
        catalog.admit(call, id)
        // Looked up before the turn, so that a slow answer holds up nobody.
        val item = item(id, saved)
        val job =
            turn.takeWithin(ANSWER_LIMIT_MS, call) {
                // What is as asked for already is left alone, and nobody is told.
                if (isSaved(id) == saved) {
                    null
                } else {
                    item.save(saved).also { call.tell(if (saved) AiToolChange.SAVED else AiToolChange.UNSAVED, name = item.name) }
                }
            } ?: fail(STILL_BUSY)
        val onYouTube = job.await()
        return buildJsonObject {
            put("saved", saved)
            // Told only of what has changed, so that it says what was saved before.
            onYouTube?.takeIf { call.sees(AiToolAccess.LIBRARY) }?.let { put("on_youtube", it) }
        }
    }

    private suspend fun isSaved(id: AiItemId): Boolean =
        when (id.kind) {
            AiItemId.Kind.SONG -> songs.getSongById(id.value).firstOrNull()?.liked == true
            AiItemId.Kind.ALBUM -> albums.getAlbum(id.value).firstOrNull()?.liked == true
            AiItemId.Kind.PLAYLIST -> playlists.getPlaylist(id.value).firstOrNull()?.liked == true
            AiItemId.Kind.PODCAST -> podcasts.getPodcast(id.value).firstOrNull()?.isFavorite == true
            AiItemId.Kind.ARTIST -> artists.getArtistById(id.value).firstOrNull()?.followed == true
            AiItemId.Kind.MY_PLAYLIST, AiItemId.Kind.LIBRARY -> true
        }

    /** Something that can be saved. [save] tells whether YouTube took it over, null when it was not asked to. */
    private class Item(val name: String?, val save: suspend (Boolean) -> Boolean?)

    /** The row is made first where there is none, as opening its page would. Taking back what was never saved needs none. */
    private suspend fun item(id: AiItemId, saved: Boolean): Item =
        when (id.kind) {
            AiItemId.Kind.SONG -> {
                val track = catalog.tracks(listOf(id.value)).first() ?: unreachable()
                Item(track.title) { liked ->
                    if (liked) edits.stored(track)
                    edits.like(listOf(id.value), liked)
                    null
                }
            }
            AiItemId.Kind.ALBUM -> {
                val stored = albums.getAlbum(id.value).firstOrNull()
                val found = if (stored == null && saved) albums.getAlbumData(id.value).firstOrNull().found() else null
                Item(stored?.title ?: found?.title) { liked ->
                    found?.let {
                        albums.insertAlbum(it.copy(thumbnails = it.thumbnails?.ifEmpty { null }).toAlbumEntity(id.value)).firstOrNull()
                        songs.remember(it.tracks)
                    }
                    albums.updateAlbumLiked(id.value, if (liked) 1 else 0)
                    null
                }
            }
            AiItemId.Kind.PLAYLIST -> {
                val stored = playlists.getPlaylist(id.value).firstOrNull()
                val row = stored ?: if (saved) playlistRow(id.value) else null
                Item(row?.title) { liked ->
                    row?.let { edits.likePlaylist(it, liked) }
                    null
                }
            }
            AiItemId.Kind.PODCAST -> {
                val stored = podcasts.getPodcast(id.value).firstOrNull()
                val found = if (stored == null && saved) podcasts.getPodcastData(id.value).firstOrNull().found() else null
                Item(stored?.title ?: found?.title) { liked ->
                    // Its row is replaced when it is there by now, and takes the episodes with it.
                    found?.takeIf { podcasts.getPodcast(id.value).firstOrNull() == null }?.let { page ->
                        podcasts.insertPodcast(page.toPodcastsEntity(id.value)).firstOrNull()
                        podcasts.insertEpisodes(page.listEpisode.map { it.toEpisodeEntity(id.value) }).firstOrNull()
                    }
                    podcasts.favoritePodcast(id.value, liked).firstOrNull()
                    null
                }
            }
            AiItemId.Kind.ARTIST -> {
                val stored = artists.getArtistById(id.value).firstOrNull()
                val found = if (stored == null && saved) catalog.artist(id.value) else null
                Item(stored?.name ?: found?.name) { followed ->
                    found?.let { artists.insertArtist(ArtistEntity(id.value, it.name, it.thumbnails?.lastOrNull()?.url)) }
                    artists.updateFollowedStatus(id.value, if (followed) 1 else 0)
                }
            }
            AiItemId.Kind.MY_PLAYLIST, AiItemId.Kind.LIBRARY -> fail("An own playlist is always in the library")
        }

    /** The row a playlist's page would store. A radio has one too, and is liked like any other. */
    private suspend fun playlistRow(id: String): PlaylistEntity {
        val page = catalog.playlistPage(id).found().first
        // toPlaylistEntity takes the last picture of the list, which an empty list does not have.
        return page.copy(id = id, thumbnails = page.thumbnails.ifEmpty { listOf(Thumbnail(544, "", 544)) }).toPlaylistEntity()
    }

    private suspend fun editPlaylist(call: ToolCall): JsonObject {
        val arguments = call.arguments
        val action = arguments.word("action", PLAYLIST_EDITS).required("action")
        if (action == "create") {
            val name = arguments.text("name", 150).required("name")
            return add(call, arguments.songs("ids", SONGS_AT_ONCE).orEmpty(), name, AiPreviewKind.CREATE, total = 0) { edits.createPlaylist(it, "") }
        }
        val id = arguments.id("id").required("id")
        if (id.kind != AiItemId.Kind.MY_PLAYLIST) fail("Only a my_playlist: can be changed. create makes a new one")
        // Its name is in every answer, and is the library's to tell.
        call.need(AiToolAccess.LIBRARY)
        val playlist = catalog.myPlaylist(id.value.toLong())
        return when (action) {
            "add" -> {
                val ids = arguments.songs("ids", SONGS_AT_ONCE).required("ids")
                add(call, ids, playlist.title, AiPreviewKind.ADD, playlist.tracks.orEmpty().size) { playlist.id }
            }
            "remove" -> remove(call, playlist, arguments.rows("rows", SONGS_AT_ONCE).required("rows"))
            "rename" -> rename(call, playlist, arguments.text("name", 150).required("name"))
            "order" -> order(call, playlist, arguments.eachRow("rows", ROWS_TO_ORDER), arguments.word("by", ORDERS))
            "delete" -> delete(call, playlist, arguments.exact("name").required("name"))
            else -> move(call, playlist, arguments.row("row").required("row"), arguments.row("after_row"))
        }
    }

    /** How far a change to a playlist has come: written by the change, read by an answer that may not wait for its end. */
    private data class Progress(
        val playlist: Long = 0,
        val total: Int = 0,
        /** Songs whose own change is made, and those of them YouTube did not take over, by their place in the batch. */
        val changed: Set<Int> = emptySet(),
        val notOnYouTube: Set<Int> = emptySet(),
        val begun: Int = 0,
        val isOver: Boolean = false,
        val alreadyThere: List<String> = emptyList(),
    ) {
        /** The one begun last counts: YouTube's part or a download may still be under way. */
        val stillGoing get() = if (isOver) 0 else total - (begun - 1).coerceAtLeast(0)

        fun after(edit: PlaylistEdit) =
            copy(
                begun = edit.index + 1,
                changed = if (edit.said is LocalResource.Success) changed + edit.index else changed,
                notOnYouTube = if (edit.said is LocalResource.Error && edit.index in changed) notOnYouTube + edit.index else notOnYouTube,
            )
    }

    /** Makes the changes to the end and tells the user what came of them, which the answer may have been too early for. */
    private suspend fun MutableStateFlow<Progress>.follow(
        call: ToolCall,
        name: String,
        what: AiToolChange,
        changes: Flow<PlaylistEdit>,
    ) {
        try {
            changes.collect { edit ->
                val isMade = edit.said is LocalResource.Success && edit.index !in value.changed
                update { it.after(edit) }
                if (what == AiToolChange.PLAYLIST_ADDED || what == AiToolChange.PLAYLIST_CREATED) call.onAdded(value.changed.size, value.total)
                // Song by song: YouTube's part can take minutes, and an open page must not show what is no longer there.
                if (isMade) reordered(value.playlist)
            }
        } catch (_: ToolFailure) {
            // Switched off while it was at it. What is changed by then is still told.
        }
        update { it.copy(isOver = true) }
        val end = value
        if (end.changed.isNotEmpty() || what == AiToolChange.PLAYLIST_CREATED) call.tell(what, end.changed.size, name)
        // Not left to the agent: its answer can be stopped, or its provider be gone by then.
        if (end.notOnYouTube.isNotEmpty()) call.tell(AiToolChange.PLAYLIST_NOT_ON_YOUTUBE, end.notOnYouTube.size, name)
    }

    /** Runs [work] in its turn and answers when it is through, or after a while with how far it is. */
    private suspend fun change(
        call: ToolCall,
        name: String,
        progress: MutableStateFlow<Progress>,
        work: suspend () -> Unit,
        more: JsonObjectBuilder.(Progress) -> Unit = {},
    ): JsonObject {
        val job = turn.takeWithin(ANSWER_LIMIT_MS, call, work) ?: fail(STILL_BUSY)
        // The agent has more time. But a downloaded playlist downloads each song before the next is added.
        withTimeoutOrNull(if (call.isAgent) AGENT_LIMIT_MS else ANSWER_LIMIT_MS) { job.await() }
        val now = progress.value
        if (now.isOver && now.total > 0 && now.changed.isEmpty()) fail("SimpMusic could not change the playlist")
        if (now.playlist == 0L) fail(STILL_BUSY)
        return buildJsonObject {
            put("id", AiItemId(AiItemId.Kind.MY_PLAYLIST, now.playlist.toString()).toString())
            put("name", name)
            more(now)
            if (now.stillGoing > 0) put("still_going", now.stillGoing)
            if (now.notOnYouTube.isNotEmpty()) put("not_on_youtube", "The playlist changed in SimpMusic, but YouTube did not take it over. The app has told the user")
        }
    }

    private suspend fun add(
        call: ToolCall,
        ids: List<String>,
        asked: String,
        kind: AiPreviewKind,
        total: Int,
        playlist: suspend (name: String) -> Long,
    ): JsonObject {
        val found = catalog.tracks(ids)
        val songs = found.filterNotNull()
        if (songs.isEmpty() && ids.isNotEmpty()) unreachable()
        val missing = ids.filterIndexed { index, _ -> found[index] == null }
        val answer = call.preview(kind, asked, songs = songs, total = total)
        val name = answer.name?.takeIf { kind == AiPreviewKind.CREATE } ?: asked
        val what = if (kind == AiPreviewKind.CREATE) AiToolChange.PLAYLIST_CREATED else AiToolChange.PLAYLIST_ADDED
        val tracks = songs.filterIndexed { index, _ -> index !in answer.without }
        if (tracks.isEmpty() && kind == AiPreviewKind.ADD) fail(REFUSED)
        val progress = MutableStateFlow(Progress(total = tracks.size))
        val work: suspend () -> Unit = {
            val id = playlist(name)
            progress.update { it.copy(playlist = id) }
            tracks.forEach { edits.stored(it) }
            val picked = edits.newTo(id, tracks.map { it.videoId })
            val isNew = picked.mapTo(HashSet()) { it.videoId }
            progress.update { now -> now.copy(total = picked.size, alreadyThere = tracks.map { it.videoId }.filterNot(isNew::contains)) }
            progress.follow(call, name, what, edits.add(id, picked, NO_WORDS, before = call::check))
        }
        return change(call, name, progress, work) { now ->
            put("added", now.changed.size)
            if (now.alreadyThere.isNotEmpty()) put("already_there", texts(now.alreadyThere.map { "song:$it" }))
            if (missing.isNotEmpty()) put("not_found", texts(missing.map { "song:$it" }))
            val leftOut = songs.filterIndexed { index, _ -> index in answer.without }
            if (leftOut.isNotEmpty()) put("left_out_by_user", texts(leftOut.map { "song:${it.videoId}" }))
        }
    }

    private suspend fun remove(call: ToolCall, playlist: LocalPlaylistEntity, asked: List<Long>): JsonObject {
        val now = catalog.myRows(playlist.id)
        if (asked.any { row -> now.none { it.id.toLong() == row } }) fail(PLAYLIST_CHANGED)
        val songs = catalog.songsIn(now.filter { it.id.toLong() in asked })
        val answer = call.preview(AiPreviewKind.REMOVE, playlist.title, songs = songs.map { it.second }, total = now.size)
        val stay = songs.filterIndexed { index, _ -> index in answer.without }.mapTo(HashSet()) { it.first.toLong() }
        val rows = (asked - stay).ifEmpty { fail(REFUSED) }
        val progress = MutableStateFlow(Progress(playlist.id, rows.size))
        val work: suspend () -> Unit = {
            val there = catalog.myRows(playlist.id).associate { it.id.toLong() to it.songId }
            val picked = rows.map { row -> row.toInt() to (there[row] ?: fail(PLAYLIST_CHANGED)) }
            val changes = edits.remove(playlist.id, picked, NO_WORDS, before = call::check) ?: fail(PLAYLIST_CHANGED)
            progress.follow(call, playlist.title, AiToolChange.PLAYLIST_REMOVED, changes)
        }
        return change(call, playlist.title, progress, work) { after ->
            put("removed", after.changed.size)
            if (stay.isNotEmpty()) put("left_in_by_user", stay.size)
        }
    }

    private suspend fun rename(call: ToolCall, playlist: LocalPlaylistEntity, name: String): JsonObject {
        call.preview(AiPreviewKind.RENAME, playlist.title, newName = name)
        val progress = MutableStateFlow(Progress(playlist.id, total = 1))
        val changes = edits.rename(playlist.id, name, NO_WORDS).map { PlaylistEdit(0, it) }
        return change(call, name, progress, work = { progress.follow(call, name, AiToolChange.PLAYLIST_RENAMED, changes) })
    }

    private suspend fun move(call: ToolCall, playlist: LocalPlaylistEntity, row: Long, after: Long?): JsonObject {
        if (row == after) fail("A row cannot go after itself")
        val named = catalog.songsIn(catalog.myRows(playlist.id).filter { it.id.toLong() == row || it.id.toLong() == after })
        val moved = named.filter { it.first.toLong() == row }.ifEmpty { fail(PLAYLIST_CHANGED) }
        val behind = after?.let { place -> (named.firstOrNull { it.first.toLong() == place } ?: fail(PLAYLIST_CHANGED)).second.title }
        call.preview(AiPreviewKind.MOVE, playlist.title, after = behind, songs = moved.map { it.second })
        val progress = MutableStateFlow(Progress(playlist.id, total = 1))
        val work: suspend () -> Unit = {
            // Read right before the move, which goes by places.
            val rows = catalog.myRows(playlist.id).map { it.id.toLong() }
            val from = rows.indexOf(row)
            val behind = after?.let(rows::indexOf)
            if (from < 0 || behind == -1) fail(PLAYLIST_CHANGED)
            val to =
                when {
                    behind == null -> 0
                    from < behind -> behind
                    else -> behind + 1
                }
            val synced = playlist.syncState == LocalPlaylistEntity.YouTubeSyncState.Synced
            val moved = edits.move(playlist.id, from, to, synced)
            if (moved !is LocalResource.Success) fail("SimpMusic could not move it")
            reordered(playlist.id)
            progress.update { it.copy(changed = setOf(0), begun = 1, isOver = true) }
        }
        return change(call, playlist.title, progress, work)
    }

    private suspend fun order(call: ToolCall, playlist: LocalPlaylistEntity, rows: List<Long>?, by: String?): JsonObject {
        if ((rows == null) == (by == null)) fail("order takes either rows or by")
        if (playlist.syncState != LocalPlaylistEntity.YouTubeSyncState.NotSynced) {
            fail("This playlist is linked to YouTube, where songs can only move one at a time: use move")
        }
        val now = catalog.myRows(playlist.id)
        val songs = catalog.songsIn(now).toMap()
        val wanted = rows?.map { if (it in 1L..Int.MAX_VALUE) it.toInt() else fail(PLAYLIST_CHANGED) } ?: sorted(now, songs, by.required("by"))
        if (wanted.size != now.size || !now.all { it.id in wanted }) fail(PLAYLIST_CHANGED)
        call.preview(AiPreviewKind.ORDER, playlist.title, songs = wanted.mapNotNull(songs::get), total = now.size)
        val progress = MutableStateFlow(Progress(playlist.id, total = 1))
        val work: suspend () -> Unit = {
            if (!localPlaylists.setPlaylistOrder(playlist.id, wanted)) fail(PLAYLIST_CHANGED)
            reordered(playlist.id)
            call.tell(AiToolChange.PLAYLIST_ORDERED, name = playlist.title)
            progress.update { it.copy(changed = setOf(0), begun = 1, isOver = true) }
        }
        return change(call, playlist.title, progress, work) {
            put("note", "Shown so under \"Older first\" and \"Custom order\", the other way round under \"Newer first\", and not under \"Title\"")
        }
    }

    private fun sorted(rows: List<PairSongLocalPlaylist>, songs: Map<Int, Track>, by: String): List<Int> {
        fun <T : Comparable<T>> along(key: (Track) -> T) = rows.sortedBy { row -> songs[row.id]?.let(key) }
        return when (by) {
            "title" -> along { searchKey(it.title) }
            "artist" -> along { track -> searchKey(track.artists.orEmpty().joinToString { it.name }) }
            "album" -> along { searchKey(it.album?.name.orEmpty()) }
            "length" -> along { it.durationSeconds ?: 0 }
            "newest" -> rows.sortedByDescending { it.inPlaylist }
            "oldest" -> rows.sortedBy { it.inPlaylist }
            else -> rows.shuffled()
        }.map { it.id }
    }

    private suspend fun delete(call: ToolCall, playlist: LocalPlaylistEntity, name: String): JsonObject {
        // Whoever names songs means those, and would lose the whole playlist.
        if (listOf("ids", "rows", "by", "row", "after_row").any { call.arguments[it] != null }) {
            fail("delete takes the whole playlist away, with id and name alone. To take songs out of it use remove")
        }
        if (playlist.title != name) fail(OTHER_NAME)
        call.preview(AiPreviewKind.DELETE, playlist.title, total = playlist.tracks.orEmpty().size)
        val job =
            turn.takeWithin(ANSWER_LIMIT_MS, call) {
                if (!localPlaylists.deleteLocalPlaylistNamed(playlist.id, name)) fail(OTHER_NAME)
                call.tell(AiToolChange.PLAYLIST_DELETED, name = playlist.title)
            } ?: fail(STILL_BUSY)
        job.await()
        return buildJsonObject { put("deleted", playlist.title) }
    }

    private companion object {
        val LONG_AGO = Config.REMOVED_SONG_DATE_TIME
    }
}
