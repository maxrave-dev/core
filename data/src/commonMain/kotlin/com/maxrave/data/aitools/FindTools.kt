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

import com.maxrave.common.CHART_SUPPORTED_COUNTRY
import com.maxrave.common.searchKey
import com.maxrave.data.search.SongFinder
import com.maxrave.data.search.linkImportArtists
import com.maxrave.domain.data.entities.DownloadState
import com.maxrave.domain.data.entities.NotificationEntity
import com.maxrave.domain.data.model.aitools.AiToolAccess
import com.maxrave.domain.data.model.browse.album.Track
import com.maxrave.domain.data.model.home.Content
import com.maxrave.domain.data.model.home.HomeItem
import com.maxrave.domain.data.model.home.chart.Chart
import com.maxrave.domain.data.model.home.chart.ItemArtist
import com.maxrave.domain.data.model.mood.moodmoments.Item
import com.maxrave.domain.data.model.searchResult.playlists.PlaylistsResult
import com.maxrave.domain.manager.DataStoreManager
import com.maxrave.domain.repository.CommonRepository
import com.maxrave.domain.repository.HomeRepository
import com.maxrave.domain.repository.SearchRepository
import com.maxrave.domain.repository.SongRepository
import com.maxrave.domain.repository.StreamRepository
import com.maxrave.domain.utils.Resource
import com.maxrave.domain.utils.toTrack
import com.maxrave.ktorext.network.AppNetwork
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

private const val WANTED_AT_ONCE = 50
private const val SEARCHES_AT_ONCE = 4

/** An app may take 20 s to start before the call reaches it, and the caller waits 50 s in all. */
private val FIND_LIMIT = 25.seconds

private const val SHELVES = 8
private const val CARDS = 10
private const val NEWS = 20

private val SEARCH_KINDS = listOf("songs", "videos", "albums", "artists", "playlists", "podcasts")
private val DISCOVER_KINDS = listOf("for_you", "charts", "new_releases", "moods", "followed")

/** Finding music and looking into it. */
internal class FindTools(
    private val catalog: Catalog,
    private val finder: SongFinder,
    private val songs: SongRepository,
    private val streams: StreamRepository,
    private val searches: SearchRepository,
    private val home: HomeRepository,
    private val common: CommonRepository,
    private val dataStore: DataStoreManager,
) {
    val tools =
        listOf(
            ToolEntry(
                aiTool(
                    "search",
                    "Search",
                    "Find songs, videos, albums, artists, playlists or podcasts. " +
                        "Gives their names and ids, for play, edit_queue, open_item and lyrics, and tells nothing else about them.",
                    AiToolAccess.LISTEN,
                    readOnly = true,
                    takes =
                        mapOf(
                            "query" to takesText("What to look for, such as a title and an artist"),
                            "kind" to takesWord(SEARCH_KINDS, "What to find. songs when left out"),
                            "limit" to takesWhole(1..50, "How many at most. 10 when left out"),
                        ),
                    required = listOf("query"),
                ),
                ::search,
            ),
            ToolEntry(
                aiTool(
                    "find_songs",
                    "Find a list of songs",
                    "Find many songs at once by title and artist, such as for a playlist you put together. A song that is not there is told in " +
                        "not_found, never replaced by another. Those in not_tried were not reached in time: ask for them again. " +
                        "For more than $WANTED_AT_ONCE songs call it several times.",
                    AiToolAccess.LISTEN,
                    readOnly = true,
                    takes = mapOf("songs" to takesWanted(WANTED_AT_ONCE, "The songs. The answer names them by their place in this list, from 1")),
                    required = listOf("songs"),
                ),
                ::findSongs,
            ),
            ToolEntry(
                aiTool(
                    "discover",
                    "Something to listen to",
                    "What there is to listen to when nothing in particular is asked for: what SimpMusic suggests to the user, charts, " +
                        "new releases, music for a mood or a genre, or what the artists the user follows have released.",
                    AiToolAccess.LISTEN,
                    readOnly = true,
                    takes =
                        mapOf(
                            "kind" to takesWord(DISCOVER_KINDS, "What to look at"),
                            "mood" to takesText("moods: the name of one. All names when left out"),
                            "country" to takesText("charts: a two-letter country, ZZ for the whole world. The one chosen in SimpMusic when left out"),
                        ),
                    required = listOf("kind"),
                ),
                ::discover,
            ),
            ToolEntry(
                aiTool(
                    "open_item",
                    "Open a song, album, artist or playlist",
                    "See what is in an album, a playlist or a podcast, an artist's songs, albums and singles, or of a song its genres, tempo in bpm, key, views, and songs like it. The genres are those of that one song: none are known of an artist or an album, and nothing here tells who somebody is or what is behind a song. " +
                        "$IDS_FROM, or are links of YouTube.",
                    AiToolAccess.LISTEN,
                    readOnly = true,
                    takes =
                        mapOf(
                            "id" to takesText("A song:, album:, artist:, playlist:, podcast:, my_playlist: or library: id"),
                            "limit" to takesWhole(1..100, "How many songs at most. 50 when left out"),
                            "offset" to takesWhole(0..100_000, "my_playlist:, library: how many songs to pass over. 0 when left out"),
                        ),
                    required = listOf("id"),
                ),
                ::open,
            ),
        )

    private suspend fun search(call: ToolCall): JsonObject {
        val query = call.arguments.text("query", 200).required("query")
        val limit = call.arguments.whole("limit", 1..50) ?: 10
        val kind = call.arguments.word("kind", SEARCH_KINDS) ?: SEARCH_KINDS.first()
        if (AppNetwork.current.offlineOnly) unreachable()
        val found =
            when (kind) {
                "songs" -> searches.getSearchDataSong(query).firstOrNull().found().map { it.toTrack() }.told(limit)
                "videos" -> searches.getSearchDataVideo(query).firstOrNull().found().map { it.toTrack() }.told(limit)
                "albums" ->
                    searches.getSearchDataAlbum(query).firstOrNull().found().map { album ->
                        itemJson(AiItemId.Kind.ALBUM, album.browseId, album.title, album.artists.joinToString { it.name }) {
                            if (album.year.isNotBlank()) put("year", album.year)
                        }
                    }
                "artists" ->
                    searches.getSearchDataArtist(query).firstOrNull().found().map { itemJson(AiItemId.Kind.ARTIST, it.browseId, it.artist) }
                "playlists" -> {
                    val lists = searches.getSearchDataPlaylist(query).firstOrNull().found()
                    catalog.tellPlaylists(lists.take(limit).map { it.browseId.removePrefix("VL") })
                    lists.map { it.toJson(AiItemId.Kind.PLAYLIST) }
                }
                else -> searches.getSearchDataPodcast(query).firstOrNull().found().map { it.toJson(AiItemId.Kind.PODCAST) }
            }
        return itemsJson(found.take(limit), more = found.size > limit)
    }

    /** One more than [limit], which is how the answer knows that there are more. */
    private fun List<Track>.told(limit: Int): List<JsonObject> = take(limit + 1).also(catalog::tell).map { it.toJson() }

    private fun PlaylistsResult.toJson(kind: AiItemId.Kind) = itemJson(kind, browseId, title, author)

    private suspend fun findSongs(call: ToolCall): JsonObject {
        val wanted = call.arguments.wanted("songs", WANTED_AT_ONCE).required("songs")
        // Two songs of one name are worth the same without who they are by. search shows them all.
        wanted.firstOrNull { (_, artist) -> linkImportArtists(listOf(artist)).isEmpty() }?.let { fail("artist takes a name, and \"${it.second}\" is none") }
        if (AppNetwork.current.offlineOnly) unreachable()

        // By place. A search that failed leaves nothing here, one that found nothing leaves null.
        val answers = MutableStateFlow<Map<Int, Track?>>(emptyMap())
        val limit = Semaphore(SEARCHES_AT_ONCE)
        withTimeoutOrNull(FIND_LIMIT) {
            wanted.forEachIndexed { index, (title, artist) ->
                launch {
                    limit.withPermit {
                        finder.find(title, listOf(artist), byArtist = true).onSuccess { track -> answers.update { it + (index to track) } }
                    }
                }
            }
        }
        val told = answers.value
        if (told.isEmpty()) unreachable()
        catalog.tell(told.values.filterNotNull())

        fun places(those: (Int) -> Boolean) = JsonArray(wanted.indices.filter(those).map { JsonPrimitive(it + 1) })
        val notFound = places { it in told && told[it] == null }
        val notTried = places { it !in told }
        return itemsJson(wanted.indices.mapNotNull { index -> told[index]?.toJson { put("asked", index + 1) } }, more = false) {
            if (notFound.isNotEmpty()) put("not_found", notFound)
            if (notTried.isNotEmpty()) put("not_tried", notTried)
        }
    }

    private suspend fun discover(call: ToolCall): JsonObject {
        val kind = call.arguments.word("kind", DISCOVER_KINDS).required("kind")
        val mood = call.arguments.text("mood", 100)
        val country = call.arguments.text("country", 10)?.uppercase()
        if (mood != null && kind != "moods") fail("mood goes with kind moods")
        if (country != null && kind != "charts") fail("country goes with kind charts")
        // They tell of the user's own mixes and of whom the user follows.
        if (kind == "for_you" || kind == "followed") call.need(AiToolAccess.LIBRARY)
        if (kind == "followed") return followed()
        if (AppNetwork.current.offlineOnly) unreachable()
        val shelves =
            when (kind) {
                "for_you" ->
                    home.getHomeData(viewString = VIEWS, songString = "Song").firstOrNull().found().second
                        .let { shelves -> if (shelves.none { it.isHistory } || call.sees(AiToolAccess.HISTORY)) shelves else shelves.filterNot { it.isHistory } }
                        .asSequence().map { it.toShelf(isPublic = false) }
                "new_releases" ->
                    home.getNewRelease("New release", "Music video").firstOrNull().found().asSequence().map { it.toShelf(isPublic = true) }
                "charts" -> {
                    val countries = CHART_SUPPORTED_COUNTRY.items.toList()
                    if (country != null && country !in countries) fail("There are no charts for $country. country takes one of: ${countries.joinToString()}")
                    home.getChartData(country ?: dataStore.chartKey.first()).firstOrNull().found().toShelves()
                }
                else -> return moods(mood)
            }
        return shelvesJson(shelves)
    }

    /** Made one by one, since a playlist on a shelf that is left out has not been shown to anybody. */
    private fun shelvesJson(shelves: Sequence<JsonObject?>) =
        buildJsonObject { put("shelves", JsonArray(shelves.filterNotNull().take(SHELVES).toList().ifEmpty { unreachable() })) }

    /** Null where there is nothing on it that a tool takes. */
    private fun shelf(title: String, items: List<JsonObject>): JsonObject? =
        if (items.isEmpty()) {
            null
        } else {
            buildJsonObject {
                put("title", title)
                put("items", JsonArray(items))
            }
        }

    /** "Listen again", by where its More button leads: its title is in the user's language. */
    private val HomeItem.isHistory get() = moreEndpoint?.browseId?.endsWith("listen_again") == true

    /** The playlists of a shelf that [isPublic] can be opened by anyone from then on. */
    private fun HomeItem.toShelf(isPublic: Boolean): JsonObject? {
        val cards = contents.filterNotNull().map { it to it.id() }.filter { (_, id) -> id != null }.take(CARDS)
        catalog.tell(cards.filter { (card, _) -> card.videoId != null }.map { (card, _) -> card.toTrack() })
        if (isPublic) catalog.tellPlaylists(cards.mapNotNull { (_, id) -> id?.takeIf { it.kind == AiItemId.Kind.PLAYLIST }?.value })
        return shelf(title, cards.mapNotNull { (card, id) -> id?.let { card.toJson(it) } })
    }

    private fun Content.id(): AiItemId? =
        videoId?.let(AiItemId.Kind.SONG::of) ?: listOfNotNull(playlistId, browseId).firstNotNullOfOrNull(AiItemId::ofCard)

    private fun Content.toJson(id: AiItemId): JsonObject =
        if (id.kind == AiItemId.Kind.SONG) {
            toTrack().toJson()
        } else {
            // A playlist's card has its views where others have their artists.
            val by = if (id.kind == AiItemId.Kind.PLAYLIST) description else artists.orEmpty().joinToString { it.name }.ifBlank { description }
            itemJson(id.kind, id.value, title, by)
        }

    private fun Chart.toShelves(): Sequence<JsonObject?> =
        sequence {
            yield(ranking("Top artists", artists.itemArtists, AiItemId.Kind.ARTIST))
            yield(podcasts?.let { ranking(it.title, it.shows, AiItemId.Kind.PODCAST) })
            for (list in listChartItem) {
                val found = list.playlists.mapNotNull { playlist -> AiItemId.Kind.PLAYLIST.of(playlist.id)?.let { it to playlist } }.take(CARDS)
                catalog.tellPlaylists(found.map { (id, _) -> id.value })
                yield(shelf(list.title, found.map { (id, playlist) -> itemJson(id.kind, id.value, playlist.title, playlist.author) }))
            }
        }

    private fun ranking(title: String, rows: List<ItemArtist>, kind: AiItemId.Kind): JsonObject? =
        shelf(title, rows.mapNotNull { row -> kind.of(row.browseId)?.let { itemJson(kind, it.value, row.title) { put("rank", row.rank) } } }.take(CARDS))

    /** Without a [name] what there is, under YouTube's own headings and in the app's language. */
    private suspend fun moods(name: String?): JsonObject {
        // The stored list comes first, then the one of today.
        val sections = home.getMoodAndMomentsData().toList().lastOrNull { it is Resource.Success }.found().sections
        if (name == null) {
            return buildJsonObject {
                put("shelves", JsonArray(sections.mapNotNull { section -> shelf(section.title, section.items.map { itemNamed(it.title) }) }))
            }
        }
        val sought = searchKey(name)
        val all = sections.flatMap { it.items }
        val mood =
            all.firstOrNull { searchKey(it.title) == sought } ?: all.firstOrNull { sought in searchKey(it.title) }
                ?: fail("There is no mood or genre of that name. Ask without mood for the names")
        return shelvesJson(home.getMoodData(mood.params).firstOrNull().found().items.asSequence().map { it.toShelf() })
    }

    private fun itemNamed(name: String) = buildJsonObject { put("mood", name) }

    private fun Item.toShelf(): JsonObject? {
        val cards =
            contents
                .mapNotNull { card -> (card.videoId?.let(AiItemId.Kind.SONG::of) ?: AiItemId.ofCard(card.playlistBrowseId))?.let { it to card } }
                .take(CARDS)
        catalog.tellPlaylists(cards.mapNotNull { (id, _) -> id.takeIf { it.kind == AiItemId.Kind.PLAYLIST }?.value })
        return shelf(header, cards.map { (id, card) -> itemJson(id.kind, id.value, card.title, card.subtitle) })
    }

    /** What the bell in the app shows of artists, newest first. */
    private suspend fun followed(): JsonObject {
        val news = common.getAllNotifications().first().orEmpty().filter { it.type == NotificationEntity.TYPE_ARTIST }.sortedByDescending { it.time }
        val items =
            news.take(NEWS).map { row ->
                itemJson(AiItemId.Kind.ARTIST, row.channelId, row.name) {
                    put("time", row.time.toString())
                    put(
                        "releases",
                        JsonArray(
                            (row.single + row.album).mapNotNull { release ->
                                AiItemId.Kind.ALBUM.of(release["browseId"].orEmpty())?.let { itemJson(it.kind, it.value, release["title"].orEmpty()) }
                            },
                        ),
                    )
                }
            }
        return itemsJson(items, more = news.size > NEWS)
    }

    private suspend fun open(call: ToolCall): JsonObject {
        val asked = call.arguments.id("id").required("id")
        val limit = call.arguments.whole("limit", 1..100) ?: 50
        val offset = call.arguments.whole("offset", 0..100_000)
        if (offset != null && asked.kind != AiItemId.Kind.MY_PLAYLIST && asked.kind != AiItemId.Kind.LIBRARY) {
            fail("offset goes with a my_playlist: or library: id")
        }
        val id = catalog.settled(call, asked)
        catalog.admit(call, id)
        return when (id.kind) {
            AiItemId.Kind.SONG -> openSong(call, id.value, limit)
            AiItemId.Kind.ARTIST -> openArtist(id.value, limit)
            AiItemId.Kind.MY_PLAYLIST -> {
                val number = id.value.toLong()
                val playlist = catalog.myPlaylist(number)
                val rows = catalog.myRows(number)
                val shown = catalog.songsIn(rows.drop(offset ?: 0).take(limit))
                catalog.tell(shown.map { it.second })
                val items = shown.map { (row, track) -> track.toJson { put("row", row.toString()) } }
                itemsJson(items, more = rows.size > (offset ?: 0) + limit) {
                    put("title", playlist.title)
                    put("total", rows.size)
                }
            }
            AiItemId.Kind.LIBRARY -> {
                val which = catalog.libraryList(id)
                val tracks = catalog.songsOf(which)
                val shown = tracks.drop(offset ?: 0).take(limit)
                catalog.tell(shown)
                itemsJson(shown.map { it.toJson() }, more = tracks.size > (offset ?: 0) + limit) {
                    put("title", which.title)
                    put("total", tracks.size)
                }
            }
            else -> {
                val list = listed(id, limit)
                val shown = list.tracks.take(limit)
                catalog.tell(shown)
                itemsJson(shown.map { it.toJson() }, more = list.tracks.size > limit || !list.continuation.isNullOrEmpty()) {
                    put("id", id.toString())
                    put("title", list.title)
                    if (!list.by.isNullOrBlank()) put("by", list.by)
                    list.total?.let { put("total", it) }
                }
            }
        }
    }

    private suspend fun listed(id: AiItemId, limit: Int): Listed =
        when (id.kind) {
            AiItemId.Kind.ALBUM -> catalog.album(id.value)
            AiItemId.Kind.PODCAST -> catalog.podcast(id.value)
            else -> catalog.upTo(limit, id.value, catalog.playlist(id.value))
        }

    /** What is known of a song, and songs like it: what its radio would play. */
    private suspend fun openSong(call: ToolCall, id: String, limit: Int): JsonObject {
        val track = catalog.tracks(listOf(id)).first() ?: unreachable()
        val row = songs.getSongById(id).firstOrNull()
        val format = streams.getNewFormat(id).firstOrNull()
        val showsLibrary = call.sees(AiToolAccess.LIBRARY)
        val isOffline = AppNetwork.current.offlineOnly
        val (info, similar) =
            coroutineScope {
                val info = async { if (isOffline) songs.getSongInfoEntity(id).firstOrNull() else songs.getSongInfo(id).firstOrNull() }
                val similar = async { if (isOffline) null else songs.getRelatedData(id).firstOrNull()?.data?.first }
                info.await() to similar.await().orEmpty().take(limit)
            }
        catalog.tell(listOf(track) + similar)
        return track.toJson {
            track.album?.id?.let(AiItemId.Kind.ALBUM::of)?.let { put("album_id", it.toString()) }
            row?.genres?.takeIf { it.isNotEmpty() }?.let { genres -> put("genres_of_this_song", texts(genres.map { it.label })) }
            format?.bpm?.let { put("bpm", it) }
            format?.musicKey?.let { key -> put("key", listOfNotNull(key.replace("Sharp", "#"), format.keyScale?.lowercase()).joinToString(" ")) }
            info?.viewCount?.let { put("views", it) }
            info?.uploadDate?.takeIf { it.isNotBlank() }?.let { put("uploaded", it) }
            if (showsLibrary) {
                put("liked", row?.liked == true)
                put("downloaded", row?.downloadState == DownloadState.STATE_DOWNLOADED)
            }
            put("similar", JsonArray(similar.map { it.toJson() }))
            put(NOT_KNOWN, "what its artist makes otherwise, who else worked on it, and its story")
        }
    }

    private suspend fun openArtist(id: String, limit: Int): JsonObject {
        val artist = catalog.artist(id)
        val top = artist.songs?.results.orEmpty().map { it.toTrack() }.take(limit)
        val featured = artist.featuredOn.orEmpty()
        catalog.tell(top)
        catalog.tellPlaylists(featured.map { it.id.removePrefix("VL") })
        return buildJsonObject {
            put("name", artist.name)
            put("songs", JsonArray(top.map { it.toJson() }))
            put("albums", JsonArray(artist.albums?.results.orEmpty().map { release(it.browseId, it.title, it.year) }))
            put("singles", JsonArray(artist.singles?.results.orEmpty().map { release(it.browseId, it.title, it.year) }))
            put("playlists", JsonArray(featured.map { itemJson(AiItemId.Kind.PLAYLIST, it.id, it.title, it.author) }))
            put(NOT_KNOWN, "what styles they make, and who they are")
        }
    }

    private fun release(id: String, title: String, year: String) = itemJson(AiItemId.Kind.ALBUM, id, title) { if (year.isNotBlank()) put("year", year) }
}
