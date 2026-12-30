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

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import com.maxrave.common.Config
import com.maxrave.common.LOCAL_PLAYLIST_ID
import com.maxrave.data.library.LibraryEdits
import com.maxrave.data.lyrics.SourceLyrics
import com.maxrave.data.mediaservice.OutputChoice
import com.maxrave.data.mediaservice.QueueStarter
import com.maxrave.data.search.SongFinder
import com.maxrave.domain.data.entities.AlbumEntity
import com.maxrave.domain.data.entities.AutoEqEntryEntity
import com.maxrave.domain.data.entities.EqualizerPresetEntity
import com.maxrave.domain.data.entities.LocalPlaylistEntity
import com.maxrave.domain.data.entities.PairSongLocalPlaylist
import com.maxrave.domain.data.entities.PodcastsEntity
import com.maxrave.domain.data.entities.SongEntity
import com.maxrave.domain.data.entities.analytics.query.SongPlaySample
import com.maxrave.domain.data.entities.analytics.query.TopPlayedTracks
import com.maxrave.domain.data.model.aitools.AiCaller
import com.maxrave.domain.data.model.aitools.AiPreview
import com.maxrave.domain.data.model.aitools.AiPreviewAnswer
import com.maxrave.domain.data.model.aitools.AiPreviewKind
import com.maxrave.domain.data.model.aitools.AiToolAccess
import com.maxrave.domain.data.model.aitools.AiToolChange
import com.maxrave.domain.data.model.aitools.AiToolUse
import com.maxrave.domain.data.model.aitools.AiToolView
import com.maxrave.domain.data.model.aitools.AiToolViewKind
import com.maxrave.domain.data.model.aitools.AiToolsSettings
import com.maxrave.domain.data.model.autoeq.AutoEqCurve
import com.maxrave.domain.data.model.browse.LinkedPage
import com.maxrave.domain.data.model.browse.album.AlbumBrowse
import com.maxrave.domain.data.model.browse.album.Track
import com.maxrave.domain.data.model.browse.playlist.Author
import com.maxrave.domain.data.model.browse.playlist.PlaylistBrowse
import com.maxrave.domain.data.model.home.Content
import com.maxrave.domain.data.model.home.HomeItem
import com.maxrave.domain.data.model.listentogether.ListenTogetherRoom
import com.maxrave.domain.data.model.mediaService.QueueSource
import com.maxrave.domain.data.model.mood.Mood
import com.maxrave.domain.data.model.mood.MoodItem
import com.maxrave.domain.data.model.mood.MoodSection
import com.maxrave.domain.data.model.mood.moodmoments.Content as MoodCard
import com.maxrave.domain.data.model.mood.moodmoments.Item
import com.maxrave.domain.data.model.mood.moodmoments.MoodsMomentObject
import com.maxrave.domain.data.model.searchResult.playlists.PlaylistsResult
import com.maxrave.domain.data.model.searchResult.songs.Artist
import com.maxrave.domain.data.player.AudioOutput
import com.maxrave.domain.data.player.AudioOutputKind
import com.maxrave.domain.data.player.CrossfeedLevel
import com.maxrave.domain.data.player.EqualizerSettings
import com.maxrave.domain.data.player.GenericCastState
import com.maxrave.domain.data.player.GenericMediaItem
import com.maxrave.domain.data.player.NightLevel
import com.maxrave.domain.data.player.ReverbPreset
import com.maxrave.domain.data.type.RecentlyType
import com.maxrave.domain.manager.DataStoreManager
import com.maxrave.domain.mediaservice.handler.ControlState
import com.maxrave.domain.mediaservice.handler.MediaPlayerHandler
import com.maxrave.domain.mediaservice.handler.NowPlayingTrackState
import com.maxrave.domain.mediaservice.handler.PlayerEvent
import com.maxrave.domain.mediaservice.handler.QueueData
import com.maxrave.domain.mediaservice.handler.RepeatState
import com.maxrave.domain.mediaservice.handler.SimpleMediaState
import com.maxrave.domain.mediaservice.handler.SleepTimerState
import com.maxrave.domain.mediaservice.player.MediaPlayerInterface
import com.maxrave.domain.mediaservice.player.OutputSwitcher
import com.maxrave.domain.mediaservice.player.RemoteDevice
import com.maxrave.domain.mediaservice.player.RemoteKind
import com.maxrave.domain.mediaservice.player.RemoteOutputs
import com.maxrave.domain.repository.AlbumRepository
import com.maxrave.domain.repository.AnalyticsRepository
import com.maxrave.domain.repository.ArtistRepository
import com.maxrave.domain.repository.AutoEqRepository
import com.maxrave.domain.repository.CommonRepository
import com.maxrave.domain.repository.EqualizerRepository
import com.maxrave.domain.repository.HomeRepository
import com.maxrave.domain.repository.ListenTogetherRepository
import com.maxrave.domain.repository.LocalPlaylistRepository
import com.maxrave.domain.repository.LyricsCanvasRepository
import com.maxrave.domain.repository.PlaylistRepository
import com.maxrave.domain.repository.PodcastRepository
import com.maxrave.domain.repository.SearchRepository
import com.maxrave.domain.repository.SongRepository
import com.maxrave.domain.repository.StreamRepository
import com.maxrave.domain.utils.LocalResource
import com.maxrave.domain.utils.REPLAY_MIX_PLAYLIST_ID
import com.maxrave.domain.utils.Resource
import com.maxrave.domain.utils.toSongEntity
import java.lang.reflect.Proxy
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.LocalDateTime
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/** The tools against a player and repositories that know a few songs; a call they do not expect fails the test. */
class AiToolsTest {
    private val calls = CopyOnWriteArrayList<String>()

    private val one = track("aaaaaaaaaaa", "One")
    private val two = track("bbbbbbbbbbb", "Two")
    private val three = track("ccccccccccc", "Three")
    private val rows = linkedMapOf<String, SongEntity>()

    private val queue = MutableStateFlow<QueueData?>(null)
    private val controls = MutableStateFlow(ControlState(false, false, RepeatState.None, false, true, true, false, 0.5f))
    private val nowPlaying = MutableStateFlow(NowPlayingTrackState.initial())
    private val room = MutableStateFlow(ListenTogetherRoom())
    private var line = emptyList<GenericMediaItem>()
    private var takesEdits = true
    private var volume = 0.5f
    private var nextRow = 100L

    /** What looking a song up online waits for. */
    private var network = CompletableDeferred(Unit)
    private var album: Resource<Any> = Resource.Error("offline")
    private var storedAlbum: AlbumEntity? = null
    private var shownPlaylists = emptyList<PlaylistsResult>()

    private val myPlaylist = LocalPlaylistEntity(id = 7, title = "Mine", tracks = emptyList())
    private var myRows = emptyList<PairSongLocalPlaylist>()

    /** What happens while the rows of the playlist are read. */
    private var meanwhile: suspend () -> Unit = {}

    private var openedPodcast: PodcastsEntity? = null

    /** What YouTube says the list of a link is, by that list. */
    private val linkedPages = mutableMapOf<Any?, LinkedPage>()

    /** Null while nothing is kept of what is played. */
    private var plays: List<SongPlaySample>? = null

    /** The songs played lately, which Replay Mix is made of. */
    private var mix = emptyList<String>()
    private var homeShelves = emptyList<HomeItem>()
    private var moodShelves = emptyList<Item>()
    private val moods = listOf(MoodItem("Buồn ngủ", "sleep", 0), MoodItem("Ngủ", "night", 0))
    private var recentRows = emptyList<RecentlyType>()

    /** Settings that stay as they are set, by the names of their properties. */
    private val stored =
        mapOf(
            "NightModeEnabled" to false,
            "NightModeLevel" to NightLevel.MEDIUM,
            "CrossfeedEnabled" to false,
            "CrossfeedLevel" to CrossfeedLevel.MEDIUM,
            "ReverbEnabled" to DataStoreManager.FALSE,
            "ReverbPreset" to ReverbPreset.HALL.name,
            "DelayEnabled" to DataStoreManager.FALSE,
            "EightDEnabled" to DataStoreManager.FALSE,
            "PlaybackSpeed" to 1f,
            "Pitch" to 0,
            "CrossfadeEnabled" to DataStoreManager.FALSE,
            "CrossfadeDuration" to 0,
            "EqualizerEnabled" to DataStoreManager.FALSE,
            "EqualizerPerOutput" to false,
        ).mapValues { (_, value) -> MutableStateFlow<Any>(value) }

    /** The curves by their output, the shared one under null. */
    private val curves = mutableMapOf<String?, EqualizerSettings>(null to EqualizerSettings(emptyList(), 0f, ""))
    private var ownPresets = emptyList<EqualizerPresetEntity>()
    private var headphones = emptyList<AutoEqEntryEntity>()
    private var outputKey: String? = "speaker"
    private var outputs: List<AudioOutput>? = null
    private var isCasting = false

    private val provider = MutableStateFlow(DataStoreManager.AI_PROVIDER_GEMINI)

    /** What YouTube Music finds, by the whole query. */
    private var found: suspend (String) -> Result<List<Track>> = { Result.success(emptyList()) }

    /** How long one song takes to be added. */
    private var addingTakes = 0L
    private var youTubeSays: suspend () -> LocalResource<String> = { LocalResource.Success("") }

    private inline fun <reified T : Any> fake(crossinline answer: (name: String, args: List<Any?>) -> Any?): T {
        val type = T::class.java
        return Proxy.newProxyInstance(type.classLoader, arrayOf(type)) { self, method, args ->
            when (method.name) {
                "toString" -> type.simpleName
                "hashCode" -> System.identityHashCode(self)
                "equals" -> self === args[0]
                else -> answer(method.name, args.orEmpty().toList())
            }
        } as T
    }

    private fun unexpected(name: String): Nothing = error("Unexpected call: $name")

    private val player =
        fake<MediaPlayerInterface> { name, args ->
            when (name) {
                "getCurrentMediaTimeLine" -> line
                "getPlayWhenReady" -> true
                "getDuration" -> 200_000L
                "getVolume" -> volume
                "readOutputKey" -> outputKey
                "currentAudioOutputs" -> outputs
                "getAudioOutputs" -> MutableStateFlow(emptyList<AudioOutput>())
                "getEightDAvailable" -> MutableStateFlow(false)
                "selectAudioOutput" -> calls.add("output ${args[0]}").let { null }
                "play", "pause" -> calls.add(name).let { null }
                else -> unexpected(name)
            }
        }

    private val handler =
        fake<MediaPlayerHandler> { name, args ->
            when (name) {
                "getPlayer" -> player
                "getCastState" -> MutableStateFlow(GenericCastState(isRemote = isCasting))
                "getQueueData" -> queue
                "getControlState" -> controls
                "getNowPlayingState" -> nowPlaying
                "getSleepTimerState" -> MutableStateFlow(SleepTimerState(false, 0))
                "getSimpleMediaState" -> MutableStateFlow<SimpleMediaState>(SimpleMediaState.Initial)
                "getPlayerDuration" -> 200_000L
                "getProgress" -> 5_000L
                "reset" -> calls.add("reset").let { null }
                "setQueueData" -> {
                    queue.value = QueueData(data = args[0] as QueueData.Data)
                    null
                }
                "loadMediaItem" -> startPlaying()
                "addToQueue" -> takesEdits.also { calls += "add ${(args[0] as List<*>).size}" }
                "playQueueRow" -> calls.add("jump ${args[0]}").let { }
                "removeFromQueue" -> takesEdits.also { calls += "remove ${args[0]} all=${args[2]}" }
                "onPlayerEvent" -> {
                    (args[0] as? PlayerEvent.UpdateVolume)?.let { volume = it.newVolume }
                    calls.add("event ${args[0]}").let { }
                }
                else -> unexpected(name)
            }
        }

    private val songs =
        fake<SongRepository> { name, args ->
            when (name) {
                "getSongById" -> flowOf(rows[args[0]])
                "getSongsByListVideoId" -> flowOf((args[0] as List<*>).mapNotNull { rows[it] })
                "getLikedSongs" -> flowOf(rows.values.filter { it.liked })
                "getDownloadedSongs" -> flowOf(null)
                "getMostPlayedSongs" -> flowOf(rows.values.filter { it.totalPlayTime > 0 })
                "getSongInfo" -> flowOf(null)
                "getRelatedData" -> flowOf(Resource.Success(listOf(two, three) to null))
                "insertSong" -> {
                    val song = args[0] as SongEntity
                    calls += "store ${song.videoId}"
                    rows[song.videoId] = song
                    flowOf(1L)
                }
                else -> unexpected(name)
            }
        }

    private val streams =
        fake<StreamRepository> { name, args ->
            when (name) {
                "getNewFormat" -> flowOf(null)
                "getFullMetadata" ->
                    flow<Resource<Track>> {
                        network.await()
                        val found = listOf(one, two, three).find { it.videoId == args[0] }
                        emit(if (found == null) Resource.Error("nothing") else Resource.Success(found))
                    }
                else -> unexpected(name)
            }
        }

    private val albums =
        fake<AlbumRepository> { name, args ->
            when (name) {
                "getAlbumData" -> flowOf(album)
                "getAlbum" -> flowOf(storedAlbum)
                "insertAlbum" -> {
                    storedAlbum = args[0] as AlbumEntity
                    flowOf(1L)
                }
                "updateAlbumLiked" -> calls.add("album liked ${args[1]}").let { }
                else -> unexpected(name)
            }
        }

    private val localPlaylists =
        fake<LocalPlaylistRepository> { name, args ->
            when (name) {
                "getAllLocalPlaylists" -> flowOf(listOf(myPlaylist))
                "getPlaylistRows" -> myRows.also { runBlocking { meanwhile() } }
                "setPlaylistOrder" -> takesEdits.also { calls += "order ${args[1]}" }
                "deleteLocalPlaylistNamed" -> args[1] == myPlaylist.title
                "addTrackToLocalPlaylist" -> {
                    val song = args[1] as SongEntity
                    flow<LocalResource<String>> {
                        emit(LocalResource.Loading())
                        delay(addingTakes)
                        calls += "added ${song.videoId}"
                        emit(LocalResource.Success(""))
                        // YouTube's part, which must not count the song twice.
                        emit(youTubeSays())
                    }
                }
                else -> unexpected(name)
            }
        }

    private val dataStore =
        fake<DataStoreManager> { name, args ->
            val setting = stored[name.drop(3)]
            when (name) {
                "getExplicitContentEnabled" -> flowOf(DataStoreManager.TRUE)
                "getLocalTrackingEnabled" -> flowOf(if (plays == null) DataStoreManager.FALSE else DataStoreManager.TRUE)
                "getLoggedIn" -> flowOf(DataStoreManager.FALSE)
                "getAiProvider" -> provider
                "setPlayerVolume" -> Unit
                else ->
                    when {
                        setting == null -> unexpected(name)
                        name.startsWith("get") -> setting
                        else -> {
                            val value = args[0]!!
                            val kept =
                                when {
                                    value is ReverbPreset -> value.name
                                    value is Boolean && setting.value is String -> if (value) DataStoreManager.TRUE else DataStoreManager.FALSE
                                    else -> value
                                }
                            setting.compareAndSet(setting.value, kept).let { }
                        }
                    }
            }
        }

    private val search =
        fake<SearchRepository> { name, _ ->
            when (name) {
                "getSearchDataPlaylist" -> flowOf(Resource.Success(ArrayList(shownPlaylists)))
                else -> unexpected(name)
            }
        }
    private val playlists =
        fake<PlaylistRepository> { name, args ->
            when (name) {
                "getRadio" -> flowOf(Resource.Success(page(args[0] as String, listOf(one, two)) to null))
                "getPlaylistData" -> flowOf(Resource.Error<Any>("offline"))
                "getPlaylist" -> flowOf(null)
                "getLinkedPage" -> (linkedPages[args[0]] ?: LinkedPage(LinkedPage.Kind.PLAYLIST, "VL${args[0]}")).also { runBlocking { meanwhile() } }
                else -> unexpected(name)
            }
        }
    private val lyrics = fake<LyricsCanvasRepository> { name, _ -> unexpected(name) }
    private val listenTogether = fake<ListenTogetherRepository> { name, _ -> if (name == "getRoom") room else unexpected(name) }
    private val switcher =
        fake<OutputSwitcher> { name, args ->
            when (name) {
                "look" -> Unit
                "connectLan" -> true.also { calls += "receiver ${args[0]}" }
                "disconnectLan" -> {
                    calls += "receiver let go"
                    RemoteOutputs.lanDevices.value = emptyList()
                    isCasting = false
                }
                else -> unexpected(name)
            }
        }
    private val starter = QueueStarter(handler, songs, playlists, localPlaylists)

    private val store =
        object : DataStore<Preferences> {
            override val data = MutableStateFlow(emptyPreferences())

            override suspend fun updateData(transform: suspend (t: Preferences) -> Preferences) =
                transform(data.value).also { data.value = it }
        }

    private val previews = AiPreviewsImpl()

    /** The changes the user was shown, and what they say to each. Null: nothing yet. */
    private val shown = CopyOnWriteArrayList<AiPreview>()
    private var says: (AiPreview) -> AiPreviewAnswer? = { AiPreviewAnswer(accepted = true) }

    private val tools =
        AiToolsRepositoryImpl(
            store = store,
            previews = previews,
            handler = handler,
            queueStarter = starter,
            libraryEdits = LibraryEdits(songs, localPlaylists, playlists),
            sourceLyrics = SourceLyrics(dataStore, lyrics),
            dataStoreManager = dataStore,
            songs = songs,
            streams = streams,
            search = search,
            albums = albums,
            artists = fake<ArtistRepository> { name, _ -> unexpected(name) },
            playlists = playlists,
            localPlaylists = localPlaylists,
            podcasts =
                fake<PodcastRepository> { name, args ->
                    if (name == "getPodcast") flowOf(openedPodcast?.takeIf { it.podcastId == args[0] }) else unexpected(name)
                },
            lyrics = lyrics,
            analytics =
                fake<AnalyticsRepository> { name, _ ->
                    when (name) {
                        "getPlays" -> plays.orEmpty()
                        "queryTopPlayedSongsInRange" -> flowOf(mix.map { TopPlayedTracks(it, 1, 60) })
                        else -> unexpected(name)
                    }
                },
            listenTogether = listenTogether,
            home =
                fake<HomeRepository> { name, args ->
                    when (name) {
                        "getHomeData" -> flowOf(Resource.Success(Triple(null, homeShelves, null)))
                        "getMoodAndMomentsData" -> flowOf(Resource.Success(Mood(listOf(MoodSection("Moods", moods)))))
                        "getMoodData" -> flowOf(Resource.Success(MoodsMomentObject("", args[0] as String, moodShelves, "")))
                        "radioId" -> {
                            val seeds = (args[0] as List<*>).map { (it as String).removePrefix("RDAT") }
                            if (seeds.isEmpty()) null else "RDAT" + seeds.joinToString("")
                        }
                        else -> unexpected(name)
                    }
                },
            common = fake<CommonRepository> { name, _ -> if (name == "getAllRecentData") flowOf(recentRows) else unexpected(name) },
            equalizer =
                fake<EqualizerRepository> { name, args ->
                    when (name) {
                        "curveOf" -> curves[args[0]] ?: curves[null]
                        "getPresets" -> flowOf(ownPresets)
                        "update" -> {
                            @Suppress("UNCHECKED_CAST")
                            val change = args[1] as (EqualizerSettings) -> EqualizerSettings
                            val target = args[0] as String?
                            curves.put(target, change(curves[target] ?: curves.getValue(null))).let { }
                        }
                        else -> unexpected(name)
                    }
                },
            autoEq =
                fake<AutoEqRepository> { name, args ->
                    when (name) {
                        "cachedCount" -> 1
                        "search" -> headphones.filter { (args[0] as String) in it.name }
                        "loadCurve" -> AutoEqCurve(List(10) { 2f }, -2f)
                        else -> unexpected(name)
                    }
                },
            outputChoice = OutputChoice(handler, switcher),
            switcher = switcher,
            finder = SongFinder(searchSongs = { found(it) }, searchVideos = { Result.success(emptyList()) }),
        )

    private fun track(id: String, title: String) =
        Track(
            album = null,
            artists = listOf(Artist("UC1", "Someone")),
            duration = "3:20",
            durationSeconds = 200,
            isAvailable = true,
            isExplicit = false,
            likeStatus = null,
            thumbnails = null,
            title = title,
            videoId = id,
            videoType = null,
            category = null,
            feedbackTokens = null,
            resultType = null,
        )

    private fun page(id: String, tracks: List<Track>) =
        PlaylistBrowse(
            author = Author("", "YouTube Music"),
            description = null,
            duration = "",
            durationSeconds = 0,
            id = id,
            privacy = "",
            thumbnails = emptyList(),
            title = "A radio",
            trackCount = tracks.size,
            tracks = tracks,
            year = "",
        )

    private fun card(title: String, videoId: String? = null, playlistId: String? = null, browseId: String? = null) =
        Content(
            album = null,
            artists = listOf(Artist("UC1", "Someone")),
            description = "A list by someone",
            isExplicit = false,
            playlistId = playlistId,
            browseId = browseId,
            thumbnails = emptyList(),
            title = title,
            videoId = videoId,
            views = null,
        )

    private fun albumRow(list: String = "") =
        AlbumEntity(
            browseId = "MPREb_1",
            artistName = listOf("Someone"),
            audioPlaylistId = list,
            description = "",
            duration = null,
            durationSeconds = 0,
            thumbnails = null,
            title = "Stored",
            trackCount = 1,
            tracks = listOf(one.videoId),
            type = "Album",
            year = null,
        )

    /** The queue that was set begins, each of its songs in a row of its own. */
    private fun startPlaying() {
        queue.value =
            queue.value?.let { state ->
                val tracks = state.data.listTracks.map { it.copy(rowId = nextRow++) }
                state.copy(data = state.data.copy(listTracks = tracks, playingRowId = tracks.first().rowId))
            }
        nowPlaying.value = NowPlayingTrackState(GenericMediaItem.EMPTY.copy(mediaId = queue.value!!.data.playing!!.videoId), null, null)
    }

    private fun with(settings: AiToolsSettings, test: suspend CoroutineScope.() -> Unit) =
        runBlocking {
            tools.update { settings }
            val user =
                launch(Dispatchers.Default, CoroutineStart.UNDISPATCHED) {
                    previews.pending.collect { preview ->
                        if (preview == null) return@collect
                        shown += preview
                        says(preview)?.let { previews.answer(preview.id, it) }
                    }
                }
            test()
            user.cancel()
        }

    private suspend fun ask(name: String, arguments: String = "{}", stillOpen: () -> Boolean = { true }) =
        tools.call(name, Json.parseToJsonElement(arguments).jsonObject, "Claude", stillOpen = stillOpen)

    private suspend fun told(name: String, arguments: String = "{}"): JsonObject {
        val answer = ask(name, arguments)
        assertFalse(answer.isError, answer.text)
        return Json.parseToJsonElement(answer.text).jsonObject
    }

    private suspend fun refusal(name: String, arguments: String = "{}"): String {
        val answer = ask(name, arguments)
        assertTrue(answer.isError, answer.text)
        return answer.text
    }

    private fun JsonObject.text(name: String) = get(name)?.jsonPrimitive?.content

    @Test
    fun nothingIsAllowedUntilTheMainSwitchIsOn() =
        with(AiToolsSettings(ticked = AiToolAccess.entries.toSet())) {
            assertEquals(emptyList(), tools.tools(AiCaller.OUTSIDE).first())
            for (name in listOf("search", "library", "listening_stats", "playback_control")) {
                assertTrue("switched this off" in refusal(name), name)
            }
            assertEquals(emptyList<String>(), calls.toList())
        }

    @Test
    fun eachSwitchBringsItsOwnTools() =
        with(LISTEN) {
            suspend fun names() = tools.tools(AiCaller.OUTSIDE).first().map { it.name }
            val always =
                listOf(
                    "search", "find_songs", "discover", "open_item", "now_playing", "lyrics", "play", "start_radio", "playback_control", "edit_queue",
                    "sound", "outputs", "show_in_app",
                )
            assertEquals(always, names())
            assertTrue("My library" in refusal("library", """{"kind":"artists"}"""))
            assertTrue("Listening history" in refusal("listening_stats"))
            tools.update { LIBRARY }
            assertEquals(listOf("library", "save_item", "edit_playlist"), names().drop(always.size))
        }

    @Test
    fun aPlaylistIsOpenOnlyOnceASearchHasShownIt() =
        with(LISTEN) {
            shownPlaylists = listOf("VLPLshown", "VLRDTMown", "VLPLsecond").map { PlaylistsResult("Someone", it, "", "", "Playlist", emptyList(), "A list") }
            assertTrue("My library" in refusal("open_item", """{"id":"playlist:PLshown"}"""))
            assertEquals("true", told("search", """{"query":"a list","kind":"playlists","limit":2}""").text("more"))
            assertTrue("My library" in refusal("open_item", """{"id":"playlist:PLsecond"}"""), "never shown")
            // Allowed from here on, so what is left to go wrong is the network.
            assertTrue("SimpMusic found no answer" in refusal("open_item", """{"id":"playlist:PLshown"}"""))
            for (own in listOf("playlist:RDTMown", "playlist:LM", "my_playlist:7")) {
                assertTrue("My library" in refusal("open_item", """{"id":"$own"}"""), own)
                assertTrue("My library" in refusal("play", """{"ids":["$own"]}"""), own)
            }
        }

    @Test
    fun wrongArgumentsAreNamed() =
        with(LISTEN) {
            assertTrue("no tool" in refusal("format_disk"))
            assertTrue("quary" in refusal("search", """{"quary":"x"}"""))
            assertTrue("query is missing" in refusal("search"))
            assertTrue("query takes" in refusal("search", """{"query":5}"""))
            assertTrue("limit takes" in refusal("search", """{"query":"x","limit":51}"""))
            assertTrue("limit takes" in refusal("search", """{"query":"x","limit":"5"}"""))
            assertTrue("kind takes" in refusal("search", """{"query":"x","kind":"cars"}"""))
            assertTrue("no id" in refusal("open_item", """{"id":"album:VLLM"}"""))
            assertTrue("songs" in refusal("play", """{"ids":["song:aaaaaaaaaaa","album:MPREb_1"]}"""))
            assertTrue("value takes" in refusal("playback_control", """{"action":"sleep","value":{"minutes":601}}"""))
            assertTrue("rows takes" in refusal("edit_queue", """{"action":"remove","rows":[5]}"""))
        }

    @Test
    fun aSongStartsItsRadioAndTheListIsToldOnlyWithTheLibrary() =
        with(LISTEN) {
            val answer = told("play", """{"ids":["song:aaaaaaaaaaa"]}""")
            assertEquals("One", answer.getValue("playing").jsonObject.text("title"))
            assertNull(answer["from"])
            assertNull(told("now_playing")["from"])
            assertEquals("RDAMVMaaaaaaaaaaa", queue.value?.data?.playlistId)
            tools.update { LIBRARY }
            assertEquals("radio", told("now_playing").getValue("from").jsonObject.text("kind"))
            // Replay Mix says what was listened to.
            queue.update { it?.copy(data = it.data.copy(playlistId = REPLAY_MIX_PLAYLIST_ID)) }
            assertNull(told("now_playing")["from"])
            tools.update { it.copy(ticked = it.ticked + AiToolAccess.HISTORY) }
            assertTrue(ask("now_playing").tellsHistory)
            // It goes on as the radio of its last song, under the same name.
            queue.update { it?.copy(data = it.data.copy(playlistId = "RDAMVMaaaaaaaaaaa", playlistName = "Replay Mix")) }
            assertEquals("""{"kind":"radio"}""", told("now_playing")["from"].toString())
        }

    @Test
    fun songsThatLeadNowhereAreToldBesideThoseThatPlay() =
        with(LISTEN) {
            val answer = told("play", """{"ids":["song:aaaaaaaaaaa","song:zzzzzzzzzzz","song:bbbbbbbbbbb"]}""")
            assertEquals("song:zzzzzzzzzzz", (answer["not_found"] as JsonArray).single().jsonPrimitive.content)
            assertEquals(listOf("One", "Two"), queue.value?.data?.listTracks?.map { it.title })
            calls.clear()
            refusal("play", """{"ids":["song:zzzzzzzzzzz"]}""")
            assertEquals(emptyList<String>(), calls.toList())
        }

    @Test
    fun aClickEndsAPlayThatStillLooksItsSongUp() =
        with(LISTEN) {
            network = CompletableDeferred()
            val answer = async { ask("play", """{"ids":["song:aaaaaaaaaaa"]}""") }
            delay(200)
            starter.start { radio(three) }.join()
            network.complete(Unit)
            assertTrue("Something else" in answer.await().text)
            assertEquals("Three", queue.value?.data?.playing?.title)
        }

    @Test
    fun whatIsPutOnWhileALinkIsLookedUpStaysOn() =
        with(LISTEN) {
            linkedPages["OLAK5uy_1"] = LinkedPage(LinkedPage.Kind.ALBUM, "MPREb_1")
            meanwhile = { starter.start { radio(three) }.join() }
            assertTrue("Something else" in refusal("play", """{"ids":["https://music.youtube.com/playlist?list=OLAK5uy_1"]}"""))
            assertEquals("Three", queue.value?.data?.playing?.title)
        }

    @Test
    fun aSwitchThatGoesOffMeanwhileLeavesTheQueueAlone() =
        with(LISTEN) {
            network = CompletableDeferred()
            val answer = async { ask("play", """{"ids":["song:aaaaaaaaaaa"]}""") }
            delay(200)
            tools.update { AiToolsSettings() }
            network.complete(Unit)
            assertTrue("Not allowed" in answer.await().text)
            assertFalse("reset" in calls)
        }

    @Test
    fun aKeyThatNoLongerCountsStopsWhatWaits() =
        with(LISTEN) {
            network = CompletableDeferred()
            var isOpen = true
            val answer = async { ask("edit_queue", """{"action":"add","ids":["song:aaaaaaaaaaa"]}""") { isOpen } }
            delay(200)
            isOpen = false
            network.complete(Unit)
            assertTrue(answer.await().isError)
            assertEquals(emptyList<String>(), calls.toList())
        }

    @Test
    fun aCallerThatGoesAwayStartsNothing() =
        with(LISTEN) {
            network = CompletableDeferred()
            val asked = launch(start = CoroutineStart.UNDISPATCHED) { ask("play", """{"ids":["song:aaaaaaaaaaa"]}""") }
            delay(200)
            asked.cancelAndJoin()
            network.complete(Unit)
            delay(200)
            assertFalse("reset" in calls)
        }

    @Test
    fun playAndPauseSayWhatIsMeant() =
        with(LISTEN) {
            assertEquals("Nothing is playing", refusal("playback_control", """{"action":"pause"}"""))
            told("play", """{"ids":["song:aaaaaaaaaaa"]}""")
            calls.clear()
            // Still loading: not yet "playing", and pause must hold it all the same.
            told("playback_control", """{"action":"pause"}""")
            told("playback_control", """{"action":"play"}""")
            controls.value = controls.value.copy(isPlaying = true)
            told("playback_control", """{"action":"play"}""")
            assertEquals(listOf("pause", "play"), calls.toList())
            assertTrue("200 seconds" in refusal("playback_control", """{"action":"seek","value":201}"""))
        }

    @Test
    fun muteBringsBackTheVolumeThereWas() =
        with(LISTEN) {
            told("playback_control", """{"action":"mute","value":true}""")
            told("playback_control", """{"action":"mute","value":true}""")
            assertEquals(0f, volume)
            told("playback_control", """{"action":"mute","value":false}""")
            assertEquals(0.5f, volume)
            told("playback_control", """{"action":"mute","value":false}""")
            assertEquals(0.5f, volume)
        }

    @Test
    fun aVolumeNobodyMutedHereIsNotGuessed() =
        with(LISTEN) {
            volume = 0f
            assertTrue("not known" in refusal("playback_control", """{"action":"mute","value":false}"""))
        }

    @Test
    fun rowsOfTheQueueAreTextsAndGoTogetherOrNotAtAll() =
        with(LISTEN) {
            told("play", """{"ids":["song:aaaaaaaaaaa","song:bbbbbbbbbbb"]}""")
            val upcoming = told("now_playing").getValue("upcoming") as JsonArray
            val row = upcoming.single().jsonObject.getValue("row").jsonPrimitive
            assertTrue(row.isString)
            told("edit_queue", """{"action":"remove","rows":["${row.content}"]}""")
            assertEquals("remove [${row.content}] all=true", calls.last())
            takesEdits = false
            assertTrue("queue has changed" in refusal("edit_queue", """{"action":"remove","rows":["${row.content}"]}"""))
        }

    @Test
    fun whatTheUserQueuedIsLeftAloneByWhoNobodyAsked() =
        with(LISTEN) {
            told("play", """{"ids":["song:aaaaaaaaaaa","song:bbbbbbbbbbb"]}""")
            queue.update { it?.copy(data = it.data.copy(listTracks = it.data.listTracks.map { track -> track.copy(queueSource = QueueSource.QUEUED) })) }
            val order = """{"action":"remove","rows":["${queue.value!!.data.listTracks.last().rowId}"]}"""
            val answer = tools.call("edit_queue", Json.parseToJsonElement(order).jsonObject, "SimpMusic", extendsQueue = true)
            assertTrue("queued that by hand" in answer.text, answer.text)
            assertFalse(ask("edit_queue", order).isError)
        }

    @Test
    fun songsPutIntoAnEmptyQueueBeginToPlayAndNeedThatTick() =
        with(AiToolsSettings(isOutsideOn = true, ticked = setOf(AiToolAccess.QUEUE))) {
            assertTrue("Play music" in refusal("edit_queue", """{"action":"add","ids":["song:aaaaaaaaaaa"]}"""))
            assertEquals(emptyList<String>(), calls.toList())
            tools.update { LISTEN }
            told("play", """{"ids":["song:aaaaaaaaaaa"]}""")
            tools.update { it.copy(ticked = setOf(AiToolAccess.QUEUE)) }
            told("edit_queue", """{"action":"add","ids":["song:bbbbbbbbbbb"]}""")
            assertEquals("add 1", calls.last())
        }

    @Test
    fun aGuestOfARoomDoesNotSteerIt() =
        with(LISTEN) {
            told("play", """{"ids":["song:aaaaaaaaaaa"]}""")
            room.value = ListenTogetherRoom(roomCode = "ABCD1234", isHost = false)
            assertTrue("guest" in refusal("play", """{"ids":["song:bbbbbbbbbbb"]}"""))
            assertTrue("guest" in refusal("playback_control", """{"action":"next"}"""))
            assertTrue("guest" in refusal("edit_queue", """{"action":"clear"}"""))
            told("playback_control", """{"action":"pause"}""")
            val add = """{"action":"add","ids":["song:bbbbbbbbbbb"]}"""
            told("edit_queue", add)
            val unasked = tools.call("edit_queue", Json.parseToJsonElement(add).jsonObject, "SimpMusic", extendsQueue = true)
            assertTrue("guest" in unasked.text, unasked.text)
            assertEquals("guest", told("now_playing").text("room"))
        }

    @Test
    fun aDownloadedAlbumOpensWithoutANetworkAndLeavesNoRow() =
        with(LISTEN) {
            rows[one.videoId] = one.toSongEntity()
            storedAlbum = albumRow()
            val opened = told("open_item", """{"id":"album:MPREb_1"}""")
            assertEquals("Stored", opened.text("title"))
            assertEquals("album:MPREb_1", opened.text("id"))
            assertEquals("song:aaaaaaaaaaa", (opened["items"] as JsonArray).single().jsonObject.text("id"))
            assertEquals(emptyList<String>(), calls.toList())
        }

    @Test
    fun anAlbumSavedUnopenedIsStoredWithItsSongs() =
        with(LIBRARY) {
            album =
                Resource.Success(
                    AlbumBrowse(
                        artists = one.artists.orEmpty(),
                        audioPlaylistId = "",
                        description = null,
                        duration = null,
                        durationSeconds = 0,
                        thumbnails = emptyList(),
                        title = "New",
                        trackCount = 2,
                        tracks = listOf(one, two),
                        type = "Album",
                        year = null,
                    ),
                )
            told("save_item", """{"id":"album:MPREb_1","saved":true}""")
            assertEquals("New", storedAlbum?.title)
            assertEquals(listOf("store aaaaaaaaaaa", "store bbbbbbbbbbb", "album liked 1"), calls.toList())
        }

    @Test
    fun whatIsAsAskedForAlreadyIsLeftAlone() =
        with(LIBRARY) {
            assertEquals("false", told("save_item", """{"id":"song:aaaaaaaaaaa","saved":false}""").text("saved"))
            rows[two.videoId] = two.toSongEntity().copy(liked = true)
            assertEquals("true", told("save_item", """{"id":"song:bbbbbbbbbbb","saved":true}""").text("saved"))
            assertEquals(emptyList<String>(), calls.toList())
        }

    @Test
    fun whatYouTubeDidNotTakeIsToldByTheAppWhateverBecomesOfTheAnswer() =
        with(LIBRARY.copy(isAgentOn = true)) {
            val uses = CopyOnWriteArrayList<AiToolUse>()
            val listening = launch(Dispatchers.Default, CoroutineStart.UNDISPATCHED) { tools.uses.collect { uses += it } }
            val add = Json.parseToJsonElement("""{"action":"add","id":"my_playlist:7","ids":["song:aaaaaaaaaaa"]}""").jsonObject

            fun told() = uses.count { it.change == AiToolChange.PLAYLIST_NOT_ON_YOUTUBE }
            youTubeSays = { LocalResource.Error("offline") }
            assertTrue("not_on_youtube" in tools.call("edit_playlist", add, "SimpMusic", AiCaller.AGENT).text)
            delay(200)
            assertEquals(1, told())
            // Unticked while YouTube is asked, so there is no answer.
            youTubeSays = {
                tools.update { LISTEN.copy(isAgentOn = true) }
                LocalResource.Error("offline")
            }
            assertTrue(tools.call("edit_playlist", add, "SimpMusic", AiCaller.AGENT).isError)
            delay(200)
            assertEquals(2, told())
            listening.cancel()
        }

    @Test
    fun aLongListAnswersWithHowFarItIsAndKeepsItsTurn() =
        with(LIBRARY) {
            val uses = CopyOnWriteArrayList<AiToolUse>()
            val listening = launch(Dispatchers.Default, CoroutineStart.UNDISPATCHED) { tools.uses.collect { uses += it } }
            addingTakes = 6_000
            val ids = """"song:aaaaaaaaaaa","song:bbbbbbbbbbb""""
            val answer = told("edit_playlist", """{"action":"add","id":"my_playlist:7","ids":[$ids]}""")
            assertEquals("0", answer.text("added"))
            assertEquals("2", answer.text("still_going"))
            assertTrue("still changing" in refusal("save_item", """{"id":"song:aaaaaaaaaaa","saved":true}"""))
            delay(3_000)
            assertEquals(listOf("added aaaaaaaaaaa", "added bbbbbbbbbbb"), calls.filter { it.startsWith("added") })
            assertEquals(AiToolUse(AiCaller.OUTSIDE, "Claude", AiToolChange.PLAYLIST_ADDED, 2, "Mine"), uses.last { it.change != null })
            assertEquals(1, uses.count { it.change == null }, "a call is told once")
            listening.cancel()
        }

    @Test
    fun aRowThatIsGoneLeavesTheWholePlaylistAsItIs() =
        with(LIBRARY) {
            rows[one.videoId] = one.toSongEntity()
            myRows = listOf(PairSongLocalPlaylist(id = 3, playlistId = 7, songId = one.videoId))
            assertTrue("playlist has changed" in refusal("edit_playlist", """{"action":"remove","id":"my_playlist:7","rows":["3","4"]}"""))
        }

    @Test
    fun whatIsMissingIsSaidInWords() =
        with(ticking(AiToolAccess.LIBRARY, AiToolAccess.HISTORY)) {
            assertTrue("Local tracking" in refusal("listening_stats"))
            assertTrue("not signed in" in refusal("library", """{"kind":"youtube_playlists"}"""))
            assertTrue("go together" in refusal("listening_stats", """{"from":"2026-01-01"}"""))
            assertTrue("366 days" in refusal("listening_stats", """{"from":"2025-01-01","to":"2026-12-27"}"""))
        }

    @Test
    fun anIdIsWhatItsKindSays() {
        assertEquals("PL1", AiItemId.of("playlist:VLPL1")?.value)
        assertEquals("my_playlist:7", AiItemId.ofQueue(LOCAL_PLAYLIST_ID + "7").toString())
        assertNull(AiItemId.ofQueue(LOCAL_PLAYLIST_ID + "_LIKED"))
        assertEquals("library:replay_mix", AiItemId.ofQueue(REPLAY_MIX_PLAYLIST_ID).toString())
        for (wrong in listOf("album:VLLM", "artist:PL1", "podcast:MPSPSE", "playlist:MPREb_1", "song:short", "my_playlist:x", "library:recent", "LM", "")) {
            assertNull(AiItemId.of(wrong), wrong)
        }
    }

    @Test
    fun aLinkIsWhatItsPathSays() {
        val song = "song:aaaaaaaaaaa"
        val names =
            mapOf(
                "https://music.youtube.com/watch?v=aaaaaaaaaaa&list=RDAMVMaaaaaaaaaaa&si=x" to song,
                "https://www.youtube.com/watch?list=PL1&v=aaaaaaaaaaa#t=5" to song,
                "https://youtu.be/aaaaaaaaaaa?si=x" to song,
                "https://simpmusic.org/app/watch?v=aaaaaaaaaaa" to song,
                "https://music.youtube.com/playlist?list=PL1" to "playlist:PL1",
                "https://music.youtube.com/playlist?list=MPSPPL1" to "podcast:MPSPPL1",
                "https://music.youtube.com/channel/UC1" to "artist:UC1",
                "https://music.youtube.com/channel/UC%2D1" to "artist:UC-1",
                "https://youtu.be/aaaaaaaaaa%5F" to "song:aaaaaaaaaa_",
                "https://simpmusic.org/app/album?id=MPREb_1" to "album:MPREb_1",
                "https://simpmusic.org/app/album?id=MPREb%5F1" to "album:MPREb_1",
                "https://example.org/watch?v=aaaaaaaaaaa" to null,
                "https://simpmusic.org/watch?v=aaaaaaaaaaa" to null,
                "https://music.youtube.com/watch" to null,
                "file://youtube.com/watch?v=aaaaaaaaaaa" to null,
            )
        for ((link, id) in names) assertEquals(id, AiItemId.of(link)?.toString(), link)
    }

    @Test
    fun oneSongAsAnIdAndAsALinkPlaysItsRadio() =
        with(LISTEN) {
            told("play", """{"ids":["song:aaaaaaaaaaa","https://youtu.be/aaaaaaaaaaa"]}""")
            assertEquals("RDAMVMaaaaaaaaaaa", queue.value?.data?.playlistId)
        }

    @Test
    fun theShareLinkOfAnAlbumIsTheAlbum() =
        with(LIBRARY) {
            linkedPages["OLAK5uy_1"] = LinkedPage(LinkedPage.Kind.ALBUM, "MPREb_1")
            storedAlbum = albumRow("OLAK5uy_1").copy(liked = true)
            told("save_item", """{"id":"https://music.youtube.com/playlist?list=OLAK5uy_1","saved":false}""")
            assertEquals(listOf("album liked 0"), calls.toList())
        }

    @Test
    fun theLinkOfAPodcastSaysNothingOfItsHavingBeenOpened() =
        with(LISTEN) {
            val link = """{"id":"https://music.youtube.com/playlist?list=PL1"}"""
            val before = refusal("open_item", link)
            openedPodcast = PodcastsEntity(podcastId = "MPSPPL1", title = "A show", authorId = "", authorName = "", authorThumbnail = null, description = null, thumbnail = null, listEpisodes = emptyList())
            assertEquals(before, refusal("open_item", link))
        }

    @Test
    fun aListOfSongsTellsWhatIsMissingAndWhatWasNotReached() =
        with(LISTEN) {
            found = { query ->
                when {
                    query.startsWith("One") -> Result.success(listOf(two, one))
                    query.startsWith("Three") -> Result.failure(IllegalStateException())
                    // Nothing but the title speaks for it.
                    else -> Result.success(listOf(two.copy(artists = null)))
                }
            }
            val songs = listOf("One", "Two", "Three").joinToString { """{"title":"$it","artist":"Someone"}""" }
            val answer = told("find_songs", """{"songs":[$songs]}""")
            val item = (answer["items"] as JsonArray).single().jsonObject
            assertEquals("song:aaaaaaaaaaa", item.text("id"))
            assertEquals("1", item.text("asked"))
            assertEquals("[2]", answer["not_found"].toString())
            assertEquals("[3]", answer["not_tried"].toString())
            assertTrue("artist takes a name" in refusal("find_songs", """{"songs":[{"title":"One","artist":" & "}]}"""))
            assertTrue("a title and an artist" in refusal("find_songs", """{"songs":[{"title":"One"}]}"""))
            found = { Result.failure(IllegalStateException()) }
            assertTrue("no network" in refusal("find_songs", """{"songs":[$songs]}"""))
        }

    @Test
    fun aCardIsWhatItsIdSaysAndTheUsersOwnStayClosed() =
        with(LIBRARY) {
            val cards =
                listOf(
                    card("Song", videoId = "aaaaaaaaaaa", playlistId = "RDAMVMaaaaaaaaaaa"),
                    card("Album", browseId = "MPREb_1"),
                    card("Artist", browseId = "UC1"),
                    card("Mix", playlistId = "RDCLAK1"),
                    card("Page", browseId = "FEmusic_charts"),
                    null,
                )
            val again = HomeItem(contents = cards, title = "Listen again", moreEndpoint = HomeItem.MoreEndpoint("FEmusic_listen_again"))
            homeShelves = listOf(again, HomeItem(contents = cards, title = "For you"), HomeItem(contents = listOf(null), title = "Empty"))
            val shelf = (told("discover", """{"kind":"for_you"}""")["shelves"] as JsonArray).single().jsonObject
            val ids = (shelf["items"] as JsonArray).map { it.jsonObject.text("id") }
            assertEquals(listOf<String?>("song:aaaaaaaaaaa", "album:MPREb_1", "artist:UC1", "playlist:RDCLAK1"), ids)
            // What was played takes the tick for that.
            tools.update { it.copy(ticked = it.ticked + AiToolAccess.HISTORY) }
            assertEquals(2, (told("discover", """{"kind":"for_you"}""")["shelves"] as JsonArray).size)
            tools.update { LISTEN }
            assertTrue("My library" in refusal("discover", """{"kind":"for_you"}"""))
            assertTrue("My library" in refusal("open_item", """{"id":"playlist:RDCLAK1"}"""))
        }

    @Test
    fun aMoodIsFoundWithoutItsAccentsAndTheExactOneFirst() =
        with(LISTEN) {
            moodShelves = listOf(Item(contents = listOf(MoodCard("VLRDCLAK1", "Playlist", null, "Calm")), header = "Shelf"))
            assertEquals(1, (told("discover", """{"kind":"moods"}""")["shelves"] as JsonArray).size)
            val shelf = (told("discover", """{"kind":"moods","mood":"NGU"}""")["shelves"] as JsonArray).single().jsonObject
            assertEquals("playlist:RDCLAK1", (shelf["items"] as JsonArray).single().jsonObject.text("id"))
            // Shown to anyone, so anyone may open it: what is left to go wrong is the network.
            assertTrue("SimpMusic found no answer" in refusal("open_item", """{"id":"playlist:RDCLAK1"}"""))
            assertTrue("no mood" in refusal("discover", """{"kind":"moods","mood":"tax"}"""))
            assertTrue("goes with" in refusal("discover", """{"kind":"charts","mood":"ngu"}"""))
        }

    @Test
    fun aRadioIsMixedOfWhatIsThere() =
        with(LISTEN) {
            val answer = told("start_radio", """{"ids":["song:aaaaaaaaaaa","song:zzzzzzzzzzz","song:bbbbbbbbbbb"]}""")
            assertEquals("song:zzzzzzzzzzz", (answer["not_found"] as JsonArray).single().jsonPrimitive.content)
            assertEquals("RDATvaaaaaaaaaaavbbbbbbbbbbb", queue.value?.data?.playlistId)
            calls.clear()
            refusal("start_radio", """{"ids":["song:zzzzzzzzzzz"]}""")
            assertTrue("neither" in refusal("start_radio", """{"ids":["album:MPREb_1"]}"""))
            assertEquals(emptyList<String>(), calls.toList())
        }

    @Test
    fun aRowOfTheQueueIsJumpedToOnlyWhileItIsThere() =
        with(LISTEN) {
            told("play", """{"ids":["song:aaaaaaaaaaa","song:bbbbbbbbbbb"]}""")
            val row = queue.value!!.data.listTracks.last().rowId
            // What the agent has put on itself is told, or it would take it for something the user chose.
            assertEquals(starter.count + 1, ask("edit_queue", """{"action":"play","row":"$row"}""").startedAs)
            assertEquals("jump $row", calls.last())
            calls.clear()
            assertTrue("queue has changed" in refusal("edit_queue", """{"action":"play","row":"1"}"""))
            assertEquals(emptyList<String>(), calls.toList())
        }

    @Test
    fun aSongTellsOfTheLibraryOnlyWithIt() =
        with(LISTEN) {
            rows[one.videoId] = one.toSongEntity().copy(liked = true)
            val song = told("open_item", """{"id":"song:aaaaaaaaaaa"}""")
            assertEquals(2, (song["similar"] as JsonArray).size)
            assertNull(song["liked"])
            tools.update { LIBRARY }
            assertEquals("true", told("open_item", """{"id":"song:aaaaaaaaaaa"}""").text("liked"))
        }

    @Test
    fun theLibraryIsSearchedByEveryWordWithoutAccents() =
        with(LIBRARY) {
            rows[one.videoId] = one.copy(title = "Lời bài hát").toSongEntity().copy(liked = true)
            rows[two.videoId] = two.copy(title = "Bài khác").toSongEntity().copy(liked = true)
            val found = told("library", """{"kind":"liked_songs","query":"SOMEONE loi bai"}""")
            assertEquals("1", found.text("total"))
            assertEquals("song:aaaaaaaaaaa", (found["items"] as JsonArray).single().jsonObject.text("id"))
        }

    @Test
    fun theListsOfTheLibraryPlayAsTheirPagesDo() =
        with(LIBRARY) {
            rows[one.videoId] = one.toSongEntity().copy(liked = true, favoriteAt = LocalDateTime(2026, 12, 1, 9, 0))
            rows[two.videoId] = two.toSongEntity().copy(liked = true, favoriteAt = LocalDateTime(2026, 12, 2, 9, 0))
            told("play", """{"ids":["library:liked_songs"]}""")
            val favorites = queue.value!!.data
            assertEquals(listOf(two.videoId, one.videoId), favorites.listTracks.map { it.videoId })
            assertEquals("Favorite", favorites.playlistName)
            assertNull(favorites.playlistId)
            val opened = told("open_item", """{"id":"library:liked_songs","limit":1,"offset":1}""")
            assertEquals("song:aaaaaaaaaaa", (opened["items"] as JsonArray).single().jsonObject.text("id"))
            assertEquals("2", opened.text("total"))
            assertTrue("no songs" in refusal("play", """{"ids":["library:downloaded_songs"]}"""))

            // What was played most lately is the history's to tell, unless the user has asked for it in person.
            mix = listOf(two.videoId)
            for (call in listOf("play" to """{"ids":["library:replay_mix"]}""", "library" to """{"kind":"replay_mix"}""", "library" to """{"kind":"most_played"}""")) {
                assertTrue("Listening history" in refusal(call.first, call.second), call.second)
            }
            val inPerson = Json.parseToJsonElement("""{"ids":["library:replay_mix"],"shuffle":true}""").jsonObject
            assertFalse(tools.call("play", inPerson, "Siri", granted = setOf(AiToolAccess.HISTORY)).isError)
            assertEquals(REPLAY_MIX_PLAYLIST_ID, queue.value!!.data.playlistId)
            tools.update { AiToolsSettings() }
            assertTrue(tools.call("play", inPerson, "Siri", granted = AiToolAccess.entries.toSet()).isError)
        }

    @Test
    fun whatWasPlayedLastNeedsTheHistoryToo() =
        with(LIBRARY) {
            val kept = three.toSongEntity().copy(inLibrary = Config.REMOVED_SONG_DATE_TIME)
            recentRows = listOf(kept, one.toSongEntity(), albumRow(), two.toSongEntity())
            assertTrue("Listening history" in refusal("library", """{"kind":"recent"}"""))
            tools.update { ticking(AiToolAccess.LIBRARY, AiToolAccess.HISTORY) }
            val ids = (told("library", """{"kind":"recent"}""")["items"] as JsonArray).map { it.jsonObject.text("id") }
            assertEquals(listOf<String?>("song:bbbbbbbbbbb", "album:MPREb_1", "song:aaaaaaaaaaa"), ids)
        }

    @Test
    fun aLongPlaylistIsReadOnFromWhereItWasLeft() =
        with(LIBRARY) {
            rows[one.videoId] = one.toSongEntity()
            myRows = List(120) { PairSongLocalPlaylist(id = it, playlistId = 7, songId = one.videoId, position = it) }
            val rest = told("open_item", """{"id":"my_playlist:7","limit":100,"offset":100}""")
            assertEquals("120", rest.text("total"))
            assertEquals((100..119).map { "$it" }, (rest["items"] as JsonArray).map { it.jsonObject.text("row") })
            assertNull(rest["more"])
            assertTrue("offset goes" in refusal("open_item", """{"id":"album:MPREb_1","offset":1}"""))
        }

    @Test
    fun playsAreToldNewestFirstAndCountedByTheirOwnDay() =
        with(ticking(AiToolAccess.HISTORY)) {
            rows[one.videoId] = one.toSongEntity()
            plays =
                listOf(
                    SongPlaySample(one.videoId, LocalDateTime(2026, 12, 1, 23, 59, 59), 200, 180),
                    SongPlaySample("zzzzzzzzzzz", LocalDateTime(2026, 12, 2, 0, 0), 200, 20),
                    SongPlaySample(one.videoId, LocalDateTime(2026, 12, 2, 8, 30), 200, 200),
                )
            val span = """"from":"2026-12-01","to":"2026-12-02""""
            val told = told("listening_stats", """{$span,"kind":"plays","limit":2}""")
            assertEquals("3", told.text("total"))
            assertEquals("true", told.text("more"))
            val items = (told["items"] as JsonArray).map { it.jsonObject }
            assertEquals(listOf<String?>("song:aaaaaaaaaaa", "song:zzzzzzzzzzz"), items.map { it.text("id") })
            assertEquals("200", items.first().text("heard_seconds"))
            val days = (told("listening_stats", """{$span,"kind":"days"}""")["items"] as JsonArray).map { it.jsonObject }
            assertEquals(listOf<String?>("2026-12-01", "2026-12-02"), days.map { it.text("date") })
            assertEquals(listOf<String?>("1", "2"), days.map { it.text("plays") })
        }

    @Test
    fun aWrongValueChangesNothingOfTheSound() =
        with(LISTEN) {
            val before = stored.mapValues { it.value.value }
            val wrong =
                listOf(
                    """"speed":2.1""", """"pitch":13""", """"crossfade":7""", """"crossfade":"10"""", """"night_mode":"loud"""", """"bands":[1,2]""",
                    """"bands":[0,0,0,0,0,0,0,0,0,13]""", """"preamp":1""", """"preset":"No such one"""", """"output":"all"""", """"eight_d":true""",
                    """"preset":"Rock","bands":[0,0,0,0,0,0,0,0,0,0]""", """"headphones":"Nothing"""",
                )
            for (argument in wrong) refusal("sound", """{"reverb":"room",$argument}""")
            assertEquals(before, stored.mapValues { it.value.value })
            assertEquals(1, curves.size)
        }

    @Test
    fun aReceiverLocksWhatItDecodesItself() =
        with(LISTEN) {
            isCasting = true
            assertTrue("another device" in refusal("sound", """{"night_mode":"light"}"""))
            val answer = told("sound", """{"reverb":"room"}""")
            assertEquals("room", answer.text("reverb"))
            assertTrue("receiver" in answer.text("note").orEmpty())
        }

    @Test
    fun speedAndCrossfadeGoTogetherAndBack() =
        with(LISTEN) {
            told("sound", """{"crossfade":"auto"}""")
            assertTrue("crossfade is on" in refusal("sound", """{"speed":1.5}"""))
            val before = told("sound", """{"speed":1.5,"crossfade":"off"}""").getValue("before").toString()
            assertEquals(1.5f, stored.getValue("PlaybackSpeed").value)
            told("sound", before)
            assertEquals(1f, stored.getValue("PlaybackSpeed").value)
            assertEquals(DataStoreManager.TRUE, stored.getValue("CrossfadeEnabled").value)
            assertEquals(0, stored.getValue("CrossfadeDuration").value)
            assertEquals("{}", told("sound", """{"crossfade":"auto"}""").getValue("before").toString())
        }

    @Test
    fun headphonesMeasuredTwiceAreGivenToChooseFrom() =
        with(LISTEN) {
            headphones = listOf(AutoEqEntryEntity("a", "Sony XM5", "oratory1990"), AutoEqEntryEntity("b", "Sony XM5", "crinacle", "GRAS"))
            val choices = (told("sound", """{"headphones":"Sony XM5"}""")["choices"] as JsonArray).map { it.jsonPrimitive.content }
            assertEquals(listOf("Sony XM5 · oratory1990", "Sony XM5 · crinacle · GRAS"), choices)
            assertEquals(DataStoreManager.FALSE, stored.getValue("EqualizerEnabled").value)
            val answer = told("sound", """{"headphones":"${choices.last()}"}""")
            assertEquals("Sony XM5 · crinacle", answer.text("headphones"))
            assertEquals("true", answer.text("equalizer"))
            assertEquals(-2f, curves.getValue(null).preampDb)
        }

    @Test
    fun thePresetOfTheUsersOwnComesFirstAndBandsLeaveThePreamp() =
        with(LISTEN) {
            ownPresets = listOf(EqualizerPresetEntity("Rock", "1,1,1,1,1,1,1,1,1,1", -7f, 0))
            assertEquals("-7.0", told("sound", """{"preset":"rock"}""").text("preamp"))
            curves[null] = EqualizerSettings(emptyList(), -20f, "")
            assertEquals("-20.0", told("sound", """{"bands":[3,0,0,0,0,0,0,0,0,0]}""").text("preamp"))
        }

    @Test
    fun takingBackLeavesAloneWhatTheUserChangedSince() =
        with(LISTEN) {
            curves[null] = EqualizerSettings(List(10) { 1f }, 0f, "")
            val preamp = told("sound", """{"preamp":-5}""").getValue("before").toString()
            curves[null] = curves.getValue(null).copy(bandsDb = List(10) { 4f })
            told("sound", preamp)
            assertEquals(EqualizerSettings(List(10) { 4f }, 0f, ""), curves[null])

            val bands = told("sound", """{"bands":[0,0,0,0,0,0,0,0,0,0]}""").getValue("before").jsonObject
            assertEquals("false", bands.text("equalizer"))
            stored.getValue("EqualizerEnabled").value = DataStoreManager.FALSE
            told("sound", JsonObject(bands - "equalizer").toString())
            assertEquals(List(10) { 4f }, curves.getValue(null).bandsDb)
            assertEquals(DataStoreManager.FALSE, stored.getValue("EqualizerEnabled").value)
        }

    @Test
    fun aCurveGoesToTheOutputInUseAndBackToNoOther() =
        with(LISTEN) {
            stored.getValue("EqualizerPerOutput").value = true
            val before = told("sound", """{"preamp":-5}""").getValue("before").toString()
            assertEquals(-5f, curves.getValue("speaker").preampDb)
            assertEquals(0f, curves.getValue(null).preampDb)
            outputKey = "headset"
            assertTrue("another output" in refusal("sound", before))
            outputKey = null
            assertTrue("which speaker" in refusal("sound", """{"preset":"Rock"}"""))
            assertEquals("room", told("sound", """{"reverb":"room"}""").text("reverb"))
            outputKey = "speaker"
            told("sound", before)
            assertEquals(0f, curves.getValue("speaker").preampDb)
            stored.getValue("EqualizerPerOutput").value = false
            assertTrue("another output" in refusal("sound", before))
        }

    @Test
    fun anOutputIsTakenByItsNameOnlyWhenThereIsOne() =
        with(LISTEN) {
            fun output(id: String, name: String, isActive: Boolean = false) = AudioOutput(id, name, AudioOutputKind.OTHER, isActive)
            RemoteOutputs.lanDevices.value = listOf(RemoteDevice("tv", "Phòng khách", RemoteKind.DLNA, false))
            try {
                assertEquals("as last seen", told("outputs").text("computer"))
                outputs = listOf(output("auto", "", isActive = true), output("a", "Headset"), output("b", "Screen"), output("c", "screen"))
                val names = (told("outputs")["items"] as JsonArray).map { it.jsonObject.text("name") }
                assertEquals(listOf<String?>("System default", "Headset", "Screen", "screen", "Phòng khách"), names)
                assertTrue("no output" in refusal("outputs", """{"use":"Kitchen"}"""))
                assertTrue("2 outputs" in refusal("outputs", """{"use":"Screen"}"""))
                told("outputs", """{"use":"system default"}""")
                assertEquals(emptyList<String>(), calls.toList())
                told("outputs", """{"use":"phong khach"}""")
                assertEquals("receiver tv", calls.last())
                told("outputs", """{"use":"headset"}""")
                assertEquals("output a", calls.last())

                // Music a receiver has comes back first, and only then is it said to be here.
                RemoteOutputs.lanDevices.value = listOf(RemoteDevice("tv", "Phòng khách", RemoteKind.DLNA, true))
                isCasting = true
                told("outputs", """{"use":"headset"}""")
                assertEquals(listOf("output a", "receiver let go"), calls.takeLast(2).sorted())
            } finally {
                RemoteOutputs.lanDevices.value = emptyList()
            }
        }

    @Test
    fun aPlaylistIsPutInOrderWholeOrNotAtAll() =
        with(LIBRARY) {
            listOf(one.copy(title = "Émile"), two.copy(title = "zoo"), three.copy(title = "Dog")).forEach { rows[it.videoId] = it.toSongEntity() }
            myRows = listOf(one, two, three).mapIndexed { index, track -> PairSongLocalPlaylist(id = index + 1, playlistId = 7, songId = track.videoId, position = index) }
            told("edit_playlist", """{"action":"order","id":"my_playlist:7","by":"title"}""")
            assertEquals("order [3, 1, 2]", calls.last())
            told("edit_playlist", """{"action":"order","id":"my_playlist:7","rows":["2","3","1"]}""")
            assertEquals("order [2, 3, 1]", calls.last())
            assertTrue("twice" in refusal("edit_playlist", """{"action":"order","id":"my_playlist:7","rows":["2","2","1"]}"""))
            assertTrue("either" in refusal("edit_playlist", """{"action":"order","id":"my_playlist:7"}"""))
            takesEdits = false
            assertTrue("playlist has changed" in refusal("edit_playlist", """{"action":"order","id":"my_playlist:7","rows":["2","1"]}"""))
            takesEdits = true
            assertTrue("playlist has changed" in refusal("edit_playlist", """{"action":"order","id":"my_playlist:7","rows":["2","3","4294967297"]}"""))
        }

    @Test
    fun anOrderIsNotWrittenOnceTheSwitchIsOff() =
        with(LIBRARY) {
            rows[one.videoId] = one.toSongEntity()
            myRows = listOf(PairSongLocalPlaylist(id = 1, playlistId = 7, songId = one.videoId, position = 0))
            meanwhile = { tools.update { LISTEN } }
            assertTrue("Change playlists" in refusal("edit_playlist", """{"action":"order","id":"my_playlist:7","by":"title"}"""))
            assertEquals(emptyList<String>(), calls.toList())
        }

    @Test
    fun anOpenPlaylistHearsOfItsSongs() =
        with(LIBRARY) {
            val heard = CopyOnWriteArrayList<Long>()
            val listening = launch(start = CoroutineStart.UNDISPATCHED) { tools.reordered.collect { heard += it } }
            myRows = listOf(one, two).mapIndexed { index, track -> PairSongLocalPlaylist(id = index + 1, playlistId = 7, songId = track.videoId, position = index) }
            told("edit_playlist", """{"action":"order","id":"my_playlist:7","rows":["2","1"]}""")
            told("edit_playlist", """{"action":"add","id":"my_playlist:7","ids":["song:ccccccccccc"]}""")
            refusal("edit_playlist", """{"action":"delete","id":"my_playlist:7","name":"Mine","rows":["1"]}""")
            delay(100)
            assertEquals(listOf(7L, 7L), heard.toList())
            listening.cancelAndJoin()
        }

    @Test
    fun aPageIsShownOnceThereIsAWindowAndStillLeaveToAsk() =
        with(LIBRARY) {
            val shown = CopyOnWriteArrayList<AiToolView>()

            fun window() = launch(start = CoroutineStart.UNDISPATCHED) { tools.views.collect { shown += it } }
            // The window comes after the server this call has started.
            val early = async { told("show_in_app", """{"id":"my_playlist:7"}""") }
            delay(100)
            val first = window()
            assertEquals("true", early.await().text("sent"))
            told("show_in_app", """{"page":"home"}""")
            told("show_in_app", """{"id":"https://music.youtube.com/channel/UC1"}""")
            told("show_in_app", """{"id":"library:liked_songs"}""")
            delay(100)
            assertEquals(
                listOf(
                    AiToolView(AiToolViewKind.MY_PLAYLIST, "7"),
                    AiToolView(AiToolViewKind.HOME),
                    AiToolView(AiToolViewKind.ARTIST, "UC1"),
                    AiToolView(AiToolViewKind.LIBRARY, "liked_songs"),
                ),
                shown.toList(),
            )
            first.cancelAndJoin()

            val late = async { refusal("show_in_app", """{"id":"my_playlist:7"}""") }
            delay(100)
            tools.update { LISTEN }
            val second = window()
            assertTrue("My library" in late.await())
            delay(100)
            assertEquals(4, shown.size)
            second.cancelAndJoin()
        }

    @Test
    fun whatHasNoPageIsSaidSo() =
        with(LISTEN) {
            assertTrue("use play" in refusal("show_in_app", """{"id":"song:aaaaaaaaaaa"}"""))
            assertTrue("either" in refusal("show_in_app"))
            assertTrue("either" in refusal("show_in_app", """{"id":"album:MPREb_1","page":"home"}"""))
            assertTrue("Local tracking" in refusal("show_in_app", """{"page":"analytics"}"""))
            assertTrue("Nothing is playing" in refusal("show_in_app", """{"page":"queue"}"""))
            assertTrue("no video" in refusal("show_in_app", """{"page":"video"}"""))
            assertTrue("My library" in refusal("show_in_app", """{"id":"my_playlist:7"}"""))
        }

    @Test
    fun aPlaylistIsDeletedOnlyByItsNameToTheLetter() =
        with(LIBRARY) {
            assertTrue("does not fit" in refusal("edit_playlist", """{"action":"delete","id":"my_playlist:7","name":"mine"}"""))
            assertTrue("does not fit" in refusal("edit_playlist", """{"action":"delete","id":"my_playlist:7","name":"Mine "}"""))
            assertTrue("use remove" in refusal("edit_playlist", """{"action":"delete","id":"my_playlist:7","name":"Mine","rows":["1"]}"""))
            assertEquals("Mine", told("edit_playlist", """{"action":"delete","id":"my_playlist:7","name":"Mine"}""").text("deleted"))
        }

    @Test
    fun aPlaylistStaysAsItIsUntilTheUserHasSaidYes() =
        with(LIBRARY) {
            says = { null }
            val late = async { ask("edit_playlist", """{"action":"add","id":"my_playlist:7","ids":["song:aaaaaaaaaaa","song:bbbbbbbbbbb"]}""") }
            val preview = previews.pending.first { it != null }!!
            assertEquals(listOf(AiPreviewKind.ADD, "Mine", "Claude"), listOf(preview.kind, preview.name, preview.caller))
            assertEquals(listOf("One", "Two"), preview.songs.map { it.title })
            assertTrue("another change" in refusal("edit_playlist", """{"action":"rename","id":"my_playlist:7","name":"Other"}"""))
            assertEquals(emptyList<String>(), calls.toList())
            // Nothing else waits for the user: the player still does what it is told.
            told("playback_control", """{"action":"volume","value":10}""")
            previews.answer(preview.id - 1, AiPreviewAnswer(accepted = true))
            previews.answer(preview.id, AiPreviewAnswer(accepted = true, without = setOf(0)))
            val answer = Json.parseToJsonElement(late.await().text).jsonObject
            assertEquals(listOf("added bbbbbbbbbbb"), calls.filter { it.startsWith("added") })
            assertEquals("""["song:aaaaaaaaaaa"]""", answer["left_out_by_user"].toString())
            assertNull(previews.pending.value)
        }

    @Test
    fun aChangeThatMayNoLongerBeMadeIsNotShownOn() =
        with(LIBRARY) {
            says = { null }
            val refused = async { refusal("edit_playlist", """{"action":"add","id":"my_playlist:7","ids":["song:aaaaaaaaaaa"]}""") }
            previews.pending.first { it != null }
            tools.update { it.copy(ticked = it.ticked - AiToolAccess.PLAYLISTS) }
            assertTrue("Change playlists" in refused.await())
            previews.pending.first { it == null }
            assertEquals(emptyList<String>(), calls.toList())
        }

    @Test
    fun aNoLeavesEverythingAsItWasAndTellsTheAiToStop() =
        with(LIBRARY) {
            rows[one.videoId] = one.toSongEntity()
            myRows = listOf(PairSongLocalPlaylist(id = 1, playlistId = 7, songId = one.videoId, position = 0))
            says = { AiPreviewAnswer(accepted = false) }
            for (action in listOf(
                """"action":"create","name":"New","ids":["song:aaaaaaaaaaa"]""", """"action":"add","id":"my_playlist:7","ids":["song:bbbbbbbbbbb"]""",
                """"action":"remove","id":"my_playlist:7","rows":["1"]""", """"action":"rename","id":"my_playlist:7","name":"Other"""",
                """"action":"move","id":"my_playlist:7","row":"1"""", """"action":"order","id":"my_playlist:7","by":"title"""",
                """"action":"delete","id":"my_playlist:7","name":"Mine"""",
            )) {
                assertEquals(REFUSED, refusal("edit_playlist", "{$action}"), action)
            }
            assertEquals(AiPreviewKind.entries.toSet(), shown.map { it.kind }.toSet())
            assertEquals(emptyList<String>(), calls.toList())
            // All of it left out is a no as well.
            says = { AiPreviewAnswer(accepted = true, without = setOf(0)) }
            assertEquals(REFUSED, refusal("edit_playlist", """{"action":"add","id":"my_playlist:7","ids":["song:bbbbbbbbbbb"]}"""))
        }

    @Test
    fun aChangeTheUserMadeInPersonIsNotShownAgain() =
        with(LIBRARY) {
            says = { null }
            val asked = Json.parseToJsonElement("""{"action":"add","id":"my_playlist:7","ids":["song:aaaaaaaaaaa"]}""").jsonObject
            assertFalse(tools.call("edit_playlist", asked, "Siri", agreed = true).isError)
            assertEquals(emptyList<AiPreview>(), shown.toList())
        }

    @Test
    fun whatIsTickedCountsForTheAgentAndForAiApps() =
        with(AiToolsSettings(isAgentOn = true, isOutsideOn = true, ticked = setOf(AiToolAccess.LIBRARY, AiToolAccess.HISTORY))) {
            val always = listOf("search", "find_songs", "discover", "open_item", "now_playing", "lyrics")
            for (caller in AiCaller.entries) {
                assertEquals(always + listOf("library", "listening_stats"), tools.tools(caller).first().map { it.name })
            }
            val pause = Json.parseToJsonElement("""{"action":"pause"}""").jsonObject
            assertTrue("Play music" in tools.call("playback_control", pause, "SimpMusic", AiCaller.AGENT).text)
            // Kilo may keep what it is sent.
            provider.value = DataStoreManager.AI_PROVIDER_KILO
            assertEquals(always + "library", tools.tools(AiCaller.AGENT).first().map { it.name })
            // Each has a switch of its own.
            tools.update { it.copy(isOutsideOn = false) }
            assertEquals(emptyList(), tools.tools(AiCaller.OUTSIDE).first())
            assertEquals(always + "library", tools.tools(AiCaller.AGENT).first().map { it.name })
        }

    @Test
    fun whatTheOldSwitchesAllowedStaysAllowed() =
        runBlocking {
            assertEquals(AiToolsSettings(), tools.settings.first())
            store.edit {
                it[booleanPreferencesKey("enabled")] = true
                it[booleanPreferencesKey("library")] = true
            }
            assertEquals(LIBRARY, tools.settings.first())
            tools.update { LISTEN }
            assertEquals(LISTEN, tools.settings.first())
        }

    private companion object {
        val WHAT_PLAYS = setOf(AiToolAccess.PLAY, AiToolAccess.QUEUE, AiToolAccess.SOUND, AiToolAccess.OUTPUTS, AiToolAccess.VIEW)

        /** Everything about what plays, and [more]. */
        fun ticking(vararg more: AiToolAccess) = AiToolsSettings(isOutsideOn = true, ticked = WHAT_PLAYS + more)

        val LISTEN = ticking()
        val LIBRARY = ticking(AiToolAccess.LIBRARY, AiToolAccess.SAVE, AiToolAccess.PLAYLISTS)
    }
}
