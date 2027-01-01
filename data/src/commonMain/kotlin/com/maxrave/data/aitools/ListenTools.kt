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

import com.maxrave.common.LOCAL_PLAYLIST_ID
import com.maxrave.common.LOCAL_PLAYLIST_ID_SAVED_QUEUE
import com.maxrave.common.MERGING_DATA_TYPE
import com.maxrave.data.lyrics.LyricsQuery
import com.maxrave.data.lyrics.SourceLyrics
import com.maxrave.data.mediaservice.ListStart
import com.maxrave.data.mediaservice.QueueStarter
import com.maxrave.domain.data.entities.DownloadState
import com.maxrave.domain.data.model.aitools.AiLibraryList
import com.maxrave.domain.data.model.aitools.AiToolAccess
import com.maxrave.domain.data.model.aitools.AiToolChange
import com.maxrave.domain.data.model.browse.album.Track
import com.maxrave.domain.data.model.lyrics.LyricsSource
import com.maxrave.domain.data.model.mediaService.QueueSource
import com.maxrave.domain.data.model.metadata.Lyrics
import com.maxrave.domain.data.player.GenericMediaItem
import com.maxrave.domain.data.player.LiveStreamRegistry
import com.maxrave.domain.data.player.PlayerConstants
import com.maxrave.domain.extension.decodeHtmlEntities
import com.maxrave.domain.extension.isVideo
import com.maxrave.domain.manager.DataStoreManager
import com.maxrave.domain.mediaservice.handler.MediaPlayerHandler
import com.maxrave.domain.mediaservice.handler.PlayerEvent
import com.maxrave.domain.mediaservice.handler.PlaylistType
import com.maxrave.domain.mediaservice.handler.QueueData
import com.maxrave.domain.mediaservice.handler.RepeatState
import com.maxrave.domain.mediaservice.handler.SimpleMediaState
import com.maxrave.domain.mediaservice.handler.SleepTimerState
import com.maxrave.domain.repository.HomeRepository
import com.maxrave.domain.repository.ListenTogetherRepository
import com.maxrave.domain.repository.LyricsCanvasRepository
import com.maxrave.domain.repository.SongRepository
import com.maxrave.domain.utils.FilterState
import com.maxrave.domain.utils.MusicVideoType
import com.maxrave.domain.utils.REPLAY_MIX_PLAYLIST_ID
import com.maxrave.domain.utils.connectArtists
import com.maxrave.domain.utils.isLive
import com.maxrave.domain.utils.toListName
import com.maxrave.domain.utils.toLyrics
import com.maxrave.domain.utils.toSyncedLyrics
import com.maxrave.ktorext.network.AppNetwork
import com.maxrave.logger.Logger
import kotlin.math.roundToInt
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.flow.mapNotNull
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.put

private const val SONGS_AT_ONCE = 100
private const val SEEDS = 10
private const val UPCOMING = 100
private const val PLAY_LIMIT_MS = 5_000L

/** How long the sources of lyrics are asked in all, about what the player gives them. */
private val LYRICS_CHAIN = 25.seconds
private const val TRANSLATION_LIMIT_MS = 12_000L

private val CONTROLS = listOf("play", "pause", "next", "previous", "seek", "volume", "mute", "shuffle", "repeat", "sleep")
private val QUEUE_EDITS = listOf("add", "add_next", "remove", "move", "play", "clear")
private val TASTES = listOf("familiar", "blend", "discover")
private val REPEATS = mapOf("off" to PlayerConstants.REPEAT_MODE_OFF, "all" to PlayerConstants.REPEAT_MODE_ALL, "one" to PlayerConstants.REPEAT_MODE_ONE)

internal const val NOTHING_PLAYING = "Nothing is playing"
internal const val NO_SONGS = "There are no songs in it"
internal const val ROOM_GUEST = "SimpMusic is a guest in a Listen Together room, where only the host decides what plays"
private const val ELSE_STARTED = "Something else was started in the meantime"
private const val QUEUE_CHANGED = "The queue has changed. Ask now_playing for the rows it has now"

/** What plays, and the queue. */
internal class ListenTools(
    private val catalog: Catalog,
    private val turn: Turn,
    private val handler: MediaPlayerHandler,
    private val starter: QueueStarter,
    private val songs: SongRepository,
    private val home: HomeRepository,
    private val lyricsRepository: LyricsCanvasRepository,
    private val sourceLyrics: SourceLyrics,
    private val room: ListenTogetherRepository,
    private val dataStore: DataStoreManager,
) {
    /** How loud it was before mute. */
    private var loudness: Float? = null

    val tools =
        listOf(
            ToolEntry(
                aiTool(
                    "now_playing",
                    "What is playing",
                    "What SimpMusic plays now, how far it is, and what comes next in the queue. " +
                        "Each upcoming song has the row that edit_queue takes.",
                    AiToolAccess.LISTEN,
                    readOnly = true,
                    takes = mapOf("upcoming" to takesWhole(0..UPCOMING, "How many of the next songs to tell. 10 when left out")),
                ),
                ::nowPlaying,
            ),
            ToolEntry(
                aiTool(
                    "lyrics",
                    "Lyrics of a song",
                    "The lyrics of a song, of the one playing when no id is given, with a translation where there is one.",
                    AiToolAccess.LISTEN,
                    readOnly = true,
                    takes =
                        mapOf(
                            "id" to takesText("A song: id. The song playing now when left out"),
                            "language" to takesText("Also give a translation into this language, as a two-letter code like en"),
                        ),
                ),
                ::lyrics,
            ),
            ToolEntry(
                aiTool(
                    "play",
                    "Play music",
                    "Play something now, in the place of what is playing: for when the user wants to hear it, and not when they ask for ideas. One song goes on with songs like it, an artist plays their radio, " +
                        "an album, playlist or podcast plays from its start, and several songs play as a list. The user's own lists have fixed ids: " +
                        "${AiLibraryList.entries.joinToString { "library:${it.word}" }}. Other ids come from the answers of the other tools.",
                    AiToolAccess.PLAY,
                    readOnly = false,
                    takes =
                        mapOf(
                            "ids" to takesTexts(SONGS_AT_ONCE, "One id of any kind, or several song: ids"),
                            "shuffle" to takesFlag("Play a list in random order. false when left out"),
                        ),
                    required = listOf("ids"),
                ),
                ::play,
            ),
            ToolEntry(
                aiTool(
                    "start_radio",
                    "Play a radio of songs and artists",
                    "Play an endless radio mixed out of up to $SEEDS songs and artists, in the place of what is playing: for when the user wants to hear it. " +
                        "An artist stands in it with their best known song. $IDS_FROM.",
                    AiToolAccess.PLAY,
                    readOnly = false,
                    takes =
                        mapOf(
                            "ids" to takesTexts(SEEDS, "song: and artist: ids to mix"),
                            "taste" to takesWord(TASTES, "How much of it should be new to the user. SimpMusic's own choice when left out"),
                        ),
                    required = listOf("ids"),
                ),
                ::startRadio,
            ),
            ToolEntry(
                aiTool(
                    "playback_control",
                    "Control playback",
                    "Pause, go on, skip, seek, set the volume, mute, shuffle, repeat or the sleep timer.",
                    AiToolAccess.PLAY,
                    readOnly = false,
                    takes =
                        mapOf(
                            "action" to takesWord(CONTROLS, "What to do"),
                            "value" to
                                takesAny(
                                    "seek: seconds from the start. volume: 0 to 100. mute: true, or false for the volume there was before. " +
                                        "shuffle: true or false. repeat: \"off\", \"all\" or \"one\". " +
                                        "sleep: {\"minutes\": 1-600}, {\"songs\": 1-99}, \"end_of_queue\" or \"off\". The others take none",
                                    shape("number"),
                                    shape("boolean"),
                                    shape("string"),
                                    shape("object") {
                                        put("properties", JsonObject(mapOf("minutes" to shape("integer"), "songs" to shape("integer"))))
                                    },
                                ),
                        ),
                    required = listOf("action"),
                ),
                ::control,
            ),
            ToolEntry(
                aiTool(
                    "edit_queue",
                    "Change the queue",
                    "Add songs to what plays next, jump to a song of the queue, or remove, move or clear what comes next. Rows come from now_playing.",
                    AiToolAccess.QUEUE,
                    readOnly = false,
                    destructive = true,
                    takes =
                        mapOf(
                            "action" to
                                takesWord(
                                    QUEUE_EDITS,
                                    "add: after what the user queued. add_next: right after this song. remove: take rows out. " +
                                        "move: put a row elsewhere. play: jump to a row. clear: take out everything that was queued by hand",
                                ),
                            "ids" to takesTexts(SONGS_AT_ONCE, "add, add_next: song: ids"),
                            "rows" to takesTexts(SONGS_AT_ONCE, "remove: the rows to take out"),
                            "row" to takesText("move, play: the row"),
                            "after_row" to takesText("move: the row it goes after. Right after the song playing when left out"),
                        ),
                    required = listOf("action"),
                ),
                ::editQueue,
            ),
        )

    private suspend fun nowPlaying(call: ToolCall): JsonObject {
        val limit = call.arguments.whole("upcoming", 0..UPCOMING) ?: 10
        return withContext(Dispatchers.Main) {
            val queue = handler.queueData.value?.data
            val showsSource = call.seesSource(queue)
            val state = handler.nowPlayingState.value
            val controls = handler.controlState.value
            val id = playingId()
            val upcoming = queue?.upcoming.orEmpty().take(limit)
            catalog.tell(listOfNotNull(queue?.playing) + upcoming)
            val doing =
                when {
                    id == null -> "nothing"
                    controls.isPlaying -> "playing"
                    handler.player.playWhenReady && handler.simpleMediaState.value.isLoading() -> "loading"
                    else -> "paused"
                }
            buildJsonObject {
                put("state", doing)
                if (id != null) {
                    // The handler publishes the new media item before its song row arrives from Room.
                    val song = state.songEntity?.takeIf { it.videoId == id }
                    val metadata = state.mediaItem.metadata
                    val length = handler.getPlayerDuration().takeIf { it > 0 }?.let { (it / 1_000).toInt() } ?: song?.durationSeconds
                    put(
                        "song",
                        songJson(
                            id,
                            song?.title ?: metadata.title.orEmpty(),
                            song?.artistName ?: listOfNotNull(metadata.artist),
                            song?.albumName,
                            length,
                            song?.isExplicit == true,
                        ),
                    )
                    // Until the song has begun the player still tells where the one before it was.
                    if (doing != "loading") put("position", handler.getProgress().coerceAtLeast(0) / 1_000)
                    if (LiveStreamRegistry.isLive(id)) put("live", true)
                }
                put("volume", (controls.volume * 100).roundToInt())
                put("shuffle", controls.isShuffle)
                put(
                    "repeat",
                    when (controls.repeatState) {
                        RepeatState.None -> "off"
                        RepeatState.All -> "all"
                        RepeatState.One -> "one"
                    },
                )
                handler.sleepTimerState.value.toJson()?.let { put("sleep", it) }
                if (showsSource) queue?.toSource()?.let { put("from", it) }
                put(
                    "upcoming",
                    JsonArray(
                        upcoming.map { track ->
                            track.toJson {
                                put("row", track.rowId.toString())
                                put("mark", track.queueSource.name.lowercase())
                            }
                        },
                    ),
                )
                room.room.value.takeIf { it.inRoom }?.let { put("room", if (it.isHost) "host" else "guest") }
            }
        }
    }

    private fun SimpleMediaState.isLoading() =
        this is SimpleMediaState.Loading || this is SimpleMediaState.Buffering || this == SimpleMediaState.Initial

    private fun SleepTimerState.toJson() =
        when {
            atQueueEnd -> JsonPrimitive("end_of_queue")
            songsLeft > 0 -> buildJsonObject { put("songs", songsLeft) }
            timeRemaining > 0 -> buildJsonObject { put("minutes", timeRemaining) }
            else -> null
        }

    /**
     * Whether the answer may say which list [queue] plays from. Replay Mix is made of what was listened to, and says so of
     * every song in it. So can the lists without an id and the queue of the last run of the app, which are not told at all.
     */
    private suspend fun ToolCall.seesSource(queue: QueueData.Data?): Boolean {
        val id = queue?.playlistId?.takeUnless { it == LOCAL_PLAYLIST_ID_SAVED_QUEUE } ?: return false
        return sees(AiToolAccess.LIBRARY) && (id != REPLAY_MIX_PLAYLIST_ID || sees(AiToolAccess.HISTORY))
    }

    /** The list the queue plays from. Nothing in a Listen Together room, where the queue is not that list's. */
    private fun QueueData.Data.toSource(): JsonObject? {
        if (playing == null) return null
        val id = playlistId?.let(AiItemId::ofQueue)
        val name = playlistName?.takeIf { it.isNotBlank() }
        if (id == null && name == null) return null
        // Any list goes on as the radio of its last song and keeps its name, Replay Mix too.
        if (playlistId.orEmpty().startsWith(SONG_RADIO)) return buildJsonObject { put("kind", "radio") }
        return buildJsonObject {
            put("kind", if (isRadio) "radio" else id?.kind?.word ?: if (playlistType == PlaylistType.ALBUM) "album" else "playlist")
            name?.let { put("name", it) }
            id?.let { put("id", it.toString()) }
        }
    }

    private fun playingId(): String? = handler.nowPlayingState.value.mediaItem.videoId()

    private fun GenericMediaItem.videoId(): String? =
        (if (isVideo()) mediaId.removePrefix(MERGING_DATA_TYPE.VIDEO) else mediaId).takeUnless { it.isEmpty() }

    private suspend fun lyrics(call: ToolCall): JsonObject {
        val id = call.arguments.id("id")
        val language = call.arguments.text("language", 10)?.lowercase()
        if (id != null && id.kind != AiItemId.Kind.SONG) fail("lyrics takes a song: id")
        val playing = withContext(Dispatchers.Main) { playingId() }
        val videoId = id?.value ?: playing ?: fail("Nothing is playing, so an id is needed")
        val track = catalog.tracks(listOf(videoId)).first() ?: unreachable()
        if (track.isLive || LiveStreamRegistry.isLive(videoId)) fail("A live stream has no lyrics")

        val saved = lyricsRepository.getSavedLyrics(videoId).first()?.takeUnless { it.lines.isNullOrEmpty() }
        val (found, source) =
            when {
                saved != null -> saved.toLyrics() to (saved.pickedFrom?.lowercase() ?: "offline")
                AppNetwork.current.offlineOnly -> unreachable()
                else ->
                    withTimeoutOrNull(LYRICS_CHAIN) { askSources(track, isPlaying = videoId == playing) }
                        ?: fail("No lyrics were found for this song")
            }
        val translation = language?.let { translation(videoId, it) }
        return buildJsonObject {
            put("song", track.toJson())
            put("synced", found.syncType != null && found.syncType != "UNSYNCED")
            put("source", source)
            put("text", found.toText())
            translation?.let { put("translation", it.toText()) }
        }
    }

    /** As the player looks for them, but for its wish for word times, which are not told here. Nothing is saved. */
    private suspend fun askSources(track: Track, isPlaying: Boolean): Pair<Lyrics, String>? {
        val song =
            LyricsQuery(
                videoId = track.videoId,
                title = track.title,
                artist = track.artists.toListName().connectArtists(),
                artists = track.artists.toListName(),
                duration = track.durationSeconds?.takeIf { it > 0 },
            )
        val isVideo =
            if (isPlaying) handler.nowPlayingState.value.mediaItem.isVideo() else MusicVideoType.isVideoSong(track.videoType)
        val transcriptFirst = isVideo && dataStore.youtubeTranscriptForVideos.first()
        if (transcriptFirst) {
            sourceLyrics.ask(LyricsSource.YOUTUBE, song)?.let { return it.lyrics to LyricsSource.YOUTUBE.id }
        }
        for (setting in dataStore.lyricsSources.first()) {
            if (!setting.enabled || transcriptFirst && setting.source == LyricsSource.YOUTUBE) continue
            sourceLyrics.ask(setting.source, song)?.let { return it.lyrics to setting.source.id }
        }
        return null
    }

    private suspend fun translation(videoId: String, language: String): Lyrics? {
        val saved = lyricsRepository.getSavedTranslatedLyrics(videoId, language).first()?.takeUnless { it.lines.isNullOrEmpty() }
        if (saved != null) return Lyrics(lines = saved.lines, syncType = saved.syncType)
        if (AppNetwork.current.offlineOnly) return null
        return withTimeoutOrNull(TRANSLATION_LIMIT_MS) { sourceLyrics.simpMusicTranslation(videoId, language) }
            ?.takeUnless { it.lines.isNullOrEmpty() }
    }

    private fun Lyrics.toText() = toSyncedLyrics().lines.orEmpty().joinToString("\n") { decodeHtmlEntities(it.words).trim() }

    /** What one call of play has come to. It is written on Main and read once its job has ended. */
    private class Start {
        var hasBegun = false
        var holdsTurn = false
        var failure: String? = null
        var queue: QueueData.Data? = null
        var missing: List<String> = emptyList()
        var note: String? = null
    }

    private suspend fun play(call: ToolCall): JsonObject {
        val asked = call.arguments.ids("ids", SONGS_AT_ONCE).required("ids")
        val shuffle = call.arguments.flag("shuffle") ?: false
        if (asked.size > 1 && asked.any { it.kind != AiItemId.Kind.SONG }) {
            fail("Several ids can only be songs. Play one album, artist, playlist or podcast at a time")
        }
        val count = starter.count
        val ids = asked.map { catalog.settled(call, it) }
        ids.forEach { catalog.admit(call, it) }
        // A link is looked up before this takes the place of anything.
        if (starter.count != count) fail(ELSE_STARTED)
        val isSong = ids.singleOrNull()?.kind == AiItemId.Kind.SONG
        return start(call, isSong) { start, begins -> startPlaying(call, ids, shuffle, start, begins) }
    }

    /** The radio Done leads to in the app's radio builder. */
    private suspend fun startRadio(call: ToolCall): JsonObject {
        val ids = call.arguments.ids("ids", SEEDS).required("ids")
        val taste = call.arguments.word("taste", TASTES)
        ids.firstOrNull { it.kind != AiItemId.Kind.SONG && it.kind != AiItemId.Kind.ARTIST }?.let { fail("A radio is mixed out of songs and artists, and $it is neither") }
        return start(call, isSong = false) { start, begins ->
            if (AppNetwork.current.offlineOnly) unreachable()
            val (seeds, chip) =
                coroutineScope {
                    val chip = async { taste?.let { tasteChip(it) } }
                    val songs = ids.chunked(LOOKUPS_AT_ONCE).flatMap { some -> some.map { id -> async { seed(id) } }.awaitAll() }
                    songs to chip.await()
                }
            start.missing = ids.filterIndexed { index, _ -> seeds[index] == null }.map { it.toString() }
            if (taste != null && chip == null) start.note = "The taste could not be set, so the radio is as it comes"
            val tokens = seeds.filterNotNull().distinct().ifEmpty { unreachable() }.map { SONG_SEED + it }
            val radio = home.radioId(tokens, listOfNotNull(chip)) ?: unreachable()
            val playlist = catalog.playlist(radio)
            list(ListStart(playlist.tracks.notEmpty(), 0, radio, playlist.title, ListStart.Kind.PLAYLIST, playlist.continuation), begins)
        }
    }

    /** The song that stands for [id] in a radio. For an artist YouTube gives no seed but on its own page. */
    private suspend fun seed(id: AiItemId): String? =
        if (id.kind == AiItemId.Kind.SONG) {
            catalog.tracks(listOf(id.value)).first()?.videoId
        } else {
            try {
                catalog.artist(id.value).songs?.results?.firstOrNull()?.videoId
            } catch (_: ToolFailure) {
                null
            }
        }

    private suspend fun tasteChip(taste: String): String? =
        home
            .getRadioBuilder()
            .firstOrNull()
            ?.data
            ?.sections
            .orEmpty()
            .flatMap { it.groups }
            .flatMap { it.chips }
            .firstOrNull { it.icon?.name.equals(taste, ignoreCase = true) }
            ?.id

    /** Has [work] start something in the place of what plays, and answers with what plays then. */
    private suspend fun start(
        call: ToolCall,
        isSong: Boolean,
        work: suspend QueueStarter.(Start, suspend (Track) -> Unit) -> Unit,
    ): JsonObject {
        refuseGuest()
        val start = Start()
        val job =
            starter.start(numbered = { call.startedAs = it }) {
                try {
                    startAndWait(call, isSong, start, work)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (failure: ToolFailure) {
                    start.failure = failure.message
                } catch (error: Exception) {
                    Logger.e(TAG, "play failed (${error::class.simpleName})")
                    start.failure = "SimpMusic could not play that"
                } finally {
                    if (start.holdsTurn) turn.unlock()
                }
            }
        try {
            job.join()
        } catch (gone: CancellationException) {
            // Nobody waits for it any more, and it has not touched the queue yet: then it never does.
            withContext(NonCancellable + Dispatchers.Main) { if (!start.hasBegun) job.cancel() }
            throw gone
        }
        if (job.isCancelled) fail(ELSE_STARTED)
        start.failure?.let(::fail)
        val showsSource = call.seesSource(start.queue)
        return buildJsonObject {
            start.queue?.playing?.let { put("playing", it.toJson()) }
            if (showsSource) start.queue?.toSource()?.let { put("from", it) }
            if (start.missing.isNotEmpty()) put("not_found", texts(start.missing))
            start.note?.let { put("note", it) }
        }
    }

    /** Ends once the player plays a row that was not there before: every start makes new ones. */
    private suspend fun QueueStarter.startAndWait(
        call: ToolCall,
        isSong: Boolean,
        start: Start,
        work: suspend QueueStarter.(Start, suspend (Track) -> Unit) -> Unit,
    ) {
        val before = HashSet<Long>()
        val begins: suspend (Track) -> Unit = { first ->
            turn.lock()
            start.holdsTurn = true
            refuseUnplayable(first, isSong)
            refuseGuest()
            call.check()
            handler.player.getCurrentMediaTimeLine().mapTo(before) { it.rowId }
            start.hasBegun = true
        }
        work(start, begins)
        start.queue =
            withTimeoutOrNull(PLAY_LIMIT_MS) {
                handler.queueData.mapNotNull { it?.data }.first { queue -> queue.playing?.let { it.rowId !in before } == true }
            } ?: fail("SimpMusic did not play it")
    }

    private suspend fun QueueStarter.startPlaying(
        call: ToolCall,
        ids: List<AiItemId>,
        shuffle: Boolean,
        start: Start,
        begins: suspend (Track) -> Unit,
    ) {
        val id = ids.first()
        when (id.kind) {
            AiItemId.Kind.SONG -> {
                val found = catalog.tracks(ids.map { it.value })
                start.missing = ids.filterIndexed { index, _ -> found[index] == null }.map { it.toString() }
                val tracks = found.filterNotNull().ifEmpty { unreachable() }
                if (ids.size == 1) {
                    radio(tracks.first(), begins = begins)
                } else {
                    list(ListStart(tracks, 0, null, call.caller, ListStart.Kind.RADIO, null, shuffle), begins)
                }
            }
            AiItemId.Kind.ARTIST -> {
                val artist = catalog.artist(id.value)
                endpoint(artist.radioId ?: fail("This artist has no radio"), "\"${artist.name}\" Radio", begins)
            }
            AiItemId.Kind.ALBUM -> {
                val album = catalog.album(id.value)
                list(ListStart(album.tracks.notEmpty(), 0, id.value, album.title, ListStart.Kind.ALBUM, null, shuffle), begins)
            }
            AiItemId.Kind.PLAYLIST -> {
                val playlist = catalog.playlist(id.value)
                val tracks = playlist.tracks.notEmpty()
                list(ListStart(tracks, 0, id.value, playlist.title, ListStart.Kind.PLAYLIST, playlist.continuation, shuffle), begins)
            }
            AiItemId.Kind.PODCAST -> {
                val podcast = catalog.podcast(id.value)
                val episodes = podcast.tracks.notEmpty()
                // Shuffled here: the starter would ask YouTube for a playlist's own shuffle.
                val tracks = if (shuffle) episodes.shuffled() else episodes
                list(ListStart(tracks, 0, id.value, podcast.title, ListStart.Kind.PLAYLIST, null), begins)
            }
            AiItemId.Kind.LIBRARY -> {
                val which = catalog.libraryList(id)
                val all = catalog.songsOf(which).notEmpty()
                val queueId = REPLAY_MIX_PLAYLIST_ID.takeIf { which == AiLibraryList.REPLAY_MIX }
                // Shuffled here: YouTube knows none of these lists.
                val tracks = if (shuffle) all.shuffled() else all
                list(ListStart(tracks, 0, queueId, which.title, ListStart.Kind.RADIO, null), begins)
            }
            AiItemId.Kind.MY_PLAYLIST -> {
                val number = id.value.toLong()
                val playlist = catalog.myPlaylist(number)
                val tracks = songsOf(number).notEmpty()
                list(ListStart(tracks, 0, LOCAL_PLAYLIST_ID + number, playlist.title, ListStart.Kind.LOCAL_PLAYLIST, null, shuffle), begins)
            }
        }
    }

    private fun List<Track>.notEmpty(): List<Track> = ifEmpty { fail(NO_SONGS) }

    /** In the order its page shows and plays them. */
    private suspend fun songsOf(playlist: Long): List<Track> {
        val order =
            when (dataStore.localPlaylistFilter.first()) {
                DataStoreManager.LOCAL_PLAYLIST_FILTER_CUSTOM_ORDER -> FilterState.CustomOrder
                DataStoreManager.LOCAL_PLAYLIST_FILTER_NEWER_FIRST -> FilterState.NewerFirst
                DataStoreManager.LOCAL_PLAYLIST_FILTER_TITLE -> FilterState.Title
                else -> FilterState.OlderFirst
            }
        return catalog.songsOf(playlist, order)
    }

    /** What the player would turn down with no more than a message on its own screen. */
    private suspend fun refuseUnplayable(first: Track, isSong: Boolean) {
        if (first.isExplicit && dataStore.explicitContentEnabled.first() == DataStoreManager.FALSE) {
            // Not which one: it can be the song that is played most, and a refusal is not held for something private.
            fail("Explicit songs are switched off in SimpMusic, and the one this begins with is explicit")
        }
        if (isSong && AppNetwork.current.offlineOnly &&
            songs.getSongById(first.videoId).first()?.downloadState != DownloadState.STATE_DOWNLOADED
        ) {
            fail("Downloaded music only is on in SimpMusic, and \"${first.title}\" is not downloaded")
        }
    }

    private fun refuseGuest() {
        if (room.room.value.run { inRoom && !isHost }) fail(ROOM_GUEST)
    }

    private suspend fun control(call: ToolCall): JsonObject {
        val action = call.arguments.word("action", CONTROLS).required("action")
        val act = action(action, call.arguments)
        val count = starter.count
        turn.take(call) {
            withContext(Dispatchers.Main) {
                // It was meant for the music that played as it was asked for, and can have waited for its turn.
                if (action in setOf("next", "previous") && starter.count != count) fail(ELSE_STARTED)
                if (action in setOf("next", "previous", "seek", "shuffle", "repeat")) refuseGuest()
                if (action in setOf("play", "pause", "next", "previous", "seek") && playingId() == null) fail(NOTHING_PLAYING)
                act()
            }
        }
        return DONE
    }

    /** What [action] will do, with its value read already: a wrong one never waits for its turn. */
    private suspend fun action(action: String, arguments: ToolArguments): suspend () -> Unit {
        val player = handler.player
        return when (action) {
            // Not by the PlayPause event: it goes by isPlaying, and would start a song that is loading.
            "play" -> suspend { if (!handler.controlState.value.isPlaying) player.play() }
            "pause" -> suspend { player.pause() }
            "next" ->
                suspend {
                    if (!handler.controlState.value.isNextAvailable) fail("There is no next song")
                    handler.onPlayerEvent(PlayerEvent.Next)
                }
            "previous" ->
                suspend {
                    if (!handler.controlState.value.isPreviousAvailable) fail("There is no previous song")
                    handler.onPlayerEvent(PlayerEvent.Previous)
                }
            "seek" -> {
                val seconds = arguments.number("value").required("value")
                val meant = withContext(Dispatchers.Main) { playingId() }
                suspend {
                    val length = player.duration
                    when {
                        playingId() != meant -> fail("Another song is playing now")
                        meant != null && LiveStreamRegistry.isLive(meant) -> fail("A live stream cannot be moved in")
                        length <= 0 -> fail("The song is still loading")
                        seconds * 1_000 > length -> fail("The song is only ${length / 1_000} seconds long")
                    }
                    handler.onPlayerEvent(PlayerEvent.UpdateProgress((seconds * 100_000 / length).toFloat()))
                }
            }
            "volume" -> {
                val level = arguments.whole("value", 0..100).required("value") / 100f
                suspend { setVolume(level) }
            }
            // A volume of 0, as the speaker in the window makes it.
            "mute" -> {
                val on = arguments.flag("value").required("value")
                suspend {
                    val now = player.volume
                    if (on && now > 0f) {
                        loudness = now
                        setVolume(0f)
                    } else if (!on && now <= 0f) {
                        setVolume(loudness ?: fail("How loud it was before is not known. Set a volume instead"))
                    }
                }
            }
            "shuffle" -> {
                val on = arguments.flag("value").required("value")
                suspend { player.shuffleModeEnabled = on }
            }
            "repeat" -> {
                val mode = REPEATS.getValue(arguments.word("value", REPEATS.keys.toList()).required("value"))
                suspend { player.repeatMode = mode }
            }
            else -> sleep(arguments)
        }
    }

    private suspend fun setVolume(level: Float) {
        handler.onPlayerEvent(PlayerEvent.UpdateVolume(level))
        dataStore.setPlayerVolume(level)
    }

    private fun sleep(arguments: ToolArguments): suspend () -> Unit {
        val takes = "value takes {\"minutes\": 1-600}, {\"songs\": 1-99}, \"end_of_queue\" or \"off\""
        val value = arguments["value"].required("value")
        if (value is JsonPrimitive) {
            return when (value.contentOrNull) {
                "off" -> suspend { handler.sleepStop() }
                "end_of_queue" ->
                    suspend {
                        if (handler.queueData.value?.data?.neverEnds != false) fail("This queue has no end to wait for")
                        handler.sleepAtQueueEnd()
                    }
                else -> fail(takes)
            }
        }
        val (word, count) = (value as? JsonObject)?.entries?.singleOrNull()?.toPair() ?: fail(takes)
        val number = (count as? JsonPrimitive)?.takeUnless { it.isString }?.intOrNull ?: fail(takes)
        return when {
            word == "minutes" && number in 1..600 -> suspend { handler.sleepStart(number) }
            word == "songs" && number in 1..99 -> suspend { handler.sleepAfterSongs(number) }
            else -> fail(takes)
        }
    }

    private suspend fun editQueue(call: ToolCall): JsonObject {
        val arguments = call.arguments
        return when (val action = arguments.word("action", QUEUE_EDITS).required("action")) {
            "add", "add_next" -> {
                val ids = arguments.songs("ids", SONGS_AT_ONCE).required("ids")
                val found = catalog.tracks(ids)
                val tracks = found.filterNotNull().ifEmpty { unreachable() }
                val missing = ids.filterIndexed { index, _ -> found[index] == null }
                changeQueue(call) {
                    // Into an empty queue they begin to play.
                    if (handler.queueData.value?.data?.listTracks.isNullOrEmpty()) call.need(AiToolAccess.PLAY)
                    val source = if (call.extendsQueue) QueueSource.CONTEXT else QueueSource.QUEUED
                    if (!handler.addToQueue(tracks, next = action == "add_next", source)) fail("SimpMusic could not add them to the queue")
                    call.tell(AiToolChange.QUEUE_ADDED, tracks.size, tracks.singleOrNull()?.title)
                }
                buildJsonObject {
                    put("done", true)
                    if (missing.isNotEmpty()) put("not_found", texts(missing.map { "song:$it" }))
                }
            }
            "remove" -> {
                val rows = arguments.rows("rows", SONGS_AT_ONCE).required("rows").toSet()
                changeQueue(call, asHost = true) {
                    if (call.extendsQueue) refuseQueued(rows)
                    if (!handler.removeFromQueue(rows, all = true)) fail(QUEUE_CHANGED)
                    call.tell(AiToolChange.QUEUE_REMOVED, rows.size)
                }
                DONE
            }
            "move" -> {
                val row = arguments.row("row").required("row")
                val after = arguments.row("after_row")
                changeQueue(call, asHost = true) {
                    if (call.extendsQueue) refuseQueued(setOf(row))
                    val queue = handler.queueData.value?.data
                    // In front of what the user has queued it would come before it, and be taken for something they queued.
                    val queued = if (call.extendsQueue) queue?.upcoming.orEmpty().filter { it.queueSource == QueueSource.QUEUED }.map { it.rowId } else emptyList()
                    val isInFront = after == null || after == queue?.playingRowId || after in queued
                    val behind = queued.lastOrNull()?.takeIf { isInFront } ?: after ?: queue?.playingRowId ?: fail("Nothing is playing")
                    if (!handler.moveQueueRow(row, behind)) fail("That row cannot go there. $QUEUE_CHANGED")
                }
                DONE
            }
            "play" -> {
                val count = starter.count
                call.need(AiToolAccess.PLAY)
                val row = arguments.row("row").required("row")
                changeQueue(call, asHost = true) {
                    if (starter.count != count) fail(ELSE_STARTED)
                    if (handler.queueData.value?.data?.reachable.orEmpty().none { it.rowId == row }) fail(QUEUE_CHANGED)
                    // What was asked for before and is still being looked up must not take the row's place.
                    call.startedAs = starter.cancel()
                    handler.playQueueRow(row)
                }
                DONE
            }
            else -> {
                changeQueue(call, asHost = true) {
                    if (!handler.clearQueued()) fail("Nothing was queued by hand")
                    call.tell(AiToolChange.QUEUE_CLEARED)
                }
                DONE
            }
        }
    }

    /** What the user has queued by hand is left alone by somebody nobody has asked. */
    private fun refuseQueued(rows: Set<Long>) {
        val queue = handler.queueData.value?.data?.reachable.orEmpty()
        if (queue.any { it.rowId in rows && it.queueSource == QueueSource.QUEUED }) fail("The user has queued that by hand, so it stays where it is")
    }

    private suspend fun changeQueue(call: ToolCall, asHost: Boolean = false, edit: suspend () -> Unit) =
        turn.take(call) {
            withContext(Dispatchers.Main) {
                // What a guest queues is their own wish. Nobody else puts music into somebody's room.
                if (asHost || call.extendsQueue) refuseGuest()
                if (call.extendsQueue && handler.sleepTimerState.value.atQueueEnd) fail("The user wants the music to stop at the end of this queue, so it stays as it is")
                edit()
            }
        }

    private companion object {
        const val TAG = "AiTools"

        /** What the radio of one song is called, and what a queue is once it has played to its end. */
        const val SONG_RADIO = "RDAMVM"

        /** What the radio builder calls a song that was picked. */
        const val SONG_SEED = "RDATv"

        /** The command was given; whether it is heard is what now_playing tells. */
        val DONE = buildJsonObject { put("done", true) }
    }
}
