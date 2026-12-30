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

import com.maxrave.common.searchKey
import com.maxrave.domain.data.model.aitools.AiCaller
import com.maxrave.domain.data.model.aitools.AiLibraryList
import com.maxrave.domain.data.model.aitools.AiToolAccess
import com.maxrave.domain.data.model.siri.SiriFailure
import com.maxrave.domain.data.model.siri.SiriFailure.Reason
import com.maxrave.domain.data.model.siri.SiriItem
import com.maxrave.domain.mediaservice.handler.MediaPlayerHandler
import com.maxrave.domain.repository.AiToolsRepository
import com.maxrave.domain.repository.SiriRepository
import com.maxrave.domain.repository.SongRepository
import com.maxrave.domain.utils.YouTubeLikeStatus
import com.maxrave.logger.Logger
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.put

private const val CALLER = "Siri"
private const val LONGEST_QUERY = 200
private const val CHOICES = 10
private const val SONGS_AT_ONCE = 100

/**
 * What people call the lists of the Library, in English and Vietnamese, without accents and without [AROUND_NAME].
 * "Song" alone stays, as "Favorite Song" is one.
 */
private val NAMES =
    mapOf(
        AiLibraryList.REPLAY_MIX to setOf("replay mix"),
        AiLibraryList.LIKED_SONGS to setOf("favorite", "favorites", "favourite", "favourites", "liked", "yeu thich", "duoc yeu thich", "da thich"),
        AiLibraryList.MOST_PLAYED to setOf("most played", "phat nhieu nhat", "nghe nhieu nhat"),
        AiLibraryList.DOWNLOADED_SONGS to setOf("downloaded", "downloads", "download", "da tai", "da tai xuong", "da tai ve", "tai xuong", "tai ve"),
    )
private val AROUND_NAME =
    Regex("\\b(playlist|songs|music|my|the|danh sach phat|danh sach|bai hat|bai|nhac|muc|nhung|cac|cua toi|cua minh|cua anh|cua em|cho toi|cho minh|cho anh|library|thu vien|simpmusic)\\b")

/**
 * Where to look, said after what to look for: "in my library", "trên SimpMusic", "trong thư viện của SimpMusic". A
 * library with no word like "in" before it belongs to the name: "The Library Sessions", "Library of Congress".
 */
private val PLACE =
    Regex(
        "(?=\\s+(in|on|from|of|trong|trên|của|bằng|ở)\\s)" +
            "((\\s+(in|on|from|of|my|the|app|trong|trên|của|bằng|ở|ứng dụng))*\\s+(library|thư viện|SimpMusic))+(?=\\s|$)" +
            "|(\\s+(app|ứng dụng))?\\s+SimpMusic$",
        RegexOption.IGNORE_CASE,
    )
private val LIBRARY = Regex("\\b(library|thu vien)\\b")

/** What says that a playlist is meant, and what else belongs to saying so. Compared without accents. */
private val PLAYLIST = Regex("\\b(playlist|danh sach phat)\\b")
private val BEFORE_PLAYLIST = Regex("^(playlist|danh sach phat|my|the|cua toi|cua minh) ")
private val AFTER_PLAYLIST = Regex(" (playlist|cua toi|cua minh)$")

/** Whose a playlist is, to somebody who says "anh" or "em" of themselves. In a song's name it is part of it: "Vợ của anh". */
private val OWNER = Regex("\\bcua (anh|em)\\b")
private val ALBUM = Regex("\\balbum\\b")
private val SPACES = Regex("\\s+")

internal class SiriRepositoryImpl(
    private val tools: AiToolsRepository,
    private val handler: MediaPlayerHandler,
    private val songs: SongRepository,
) : SiriRepository {
    override suspend fun find(words: String): SiriItem? {
        checkSwitches()
        Logger.i(CALLER, "asked for \"$words\"")
        // Siri hands over where to look as part of what to look for: "Favorite trong library của SimpMusic".
        val asked = words.replace(PLACE, "").trim().ifEmpty { words }
        val all = plain(words)
        val isInLibrary = PLACE.findAll(words).any { LIBRARY.containsMatchIn(plain(it.value)) }
        val key = plain(asked)
        val asksPlaylist = PLAYLIST.containsMatchIn(key)

        listOf(all, key, if (asksPlaylist) key.without(OWNER) else key).flatMap { playlistNames(it) }.distinct().sortedByDescending { it.length }.firstNotNullOfOrNull { ownPlaylist(it) }?.let { return it }
        val name = key.without(AROUND_NAME)
        NAMES.entries.firstOrNull { (_, names) -> name in names || isInLibrary && names.any { it.isWithin(key) } }?.let { (list, _) -> return list.toItem() }
        if (isInLibrary) playlists().filter { plain(it.title).isWithin(all) }.maxByOrNull { it.title.length }?.let { return it }
        if (asksPlaylist) return search(asked, "playlists", 1).firstOrNull()
        if (ALBUM.containsMatchIn(key)) return search(asked, "albums", 1).firstOrNull()

        val song = search(asked, "songs", 1).firstOrNull() ?: return null
        // "Play Adele" means the singer. A song that is called what its singer is called stays the song.
        val meansArtist = plain(song.title) != key && song.by.split(", ").any { plain(it) == key }
        return if (meansArtist) search(asked, "artists", 1).firstOrNull() ?: song else song
    }

    /**
     * [words] with fewer and fewer of those at its ends that only say a playlist is meant. The longest is to be tried first:
     * "The Night" and "Night" can both be there, and so can "Workout" and "Workout Playlist".
     */
    private fun playlistNames(words: String): Sequence<String> =
        generateSequence(words) { name -> name.replaceFirst(BEFORE_PLAYLIST, "").takeIf { it != name } }
            .flatMap { start -> generateSequence(start) { name -> name.replaceFirst(AFTER_PLAYLIST, "").takeIf { it != name } } }

    private fun plain(text: String) = searchKey(text).replace(SPACES, " ").trim()

    private fun String.without(words: Regex) = replace(words, " ").replace(SPACES, " ").trim()

    private fun String.isWithin(words: String) = isNotEmpty() && " $this " in " $words "

    /** Not a word about playlists while "My library" is not ticked: what is asked for is then looked up as anything else is. */
    private suspend fun ownPlaylist(name: String): SiriItem? {
        if (name.isEmpty() || !tools.settings.first().of(AiCaller.OUTSIDE).allows(AiToolAccess.LIBRARY)) return null
        return ask("library", AiToolAccess.LIBRARY) {
            put("kind", "my_playlists")
            put("query", name.take(LONGEST_QUERY))
            put("limit", 100)
        }.items().firstOrNull { plain(it.title) == name }
    }

    override suspend fun search(words: String, kind: String): List<SiriItem> = search(words, kind, CHOICES)

    private suspend fun search(words: String, kind: String, limit: Int): List<SiriItem> {
        val query = words.trim().take(LONGEST_QUERY)
        if (query.isEmpty()) return emptyList()
        return ask("search") {
            put("query", query)
            put("kind", kind)
            put("limit", limit)
        }.items()
    }

    override suspend fun item(id: String): SiriItem {
        AiLibraryList.entries.map { it.toItem() }.firstOrNull { it.id == id }?.let { return it }
        val meant = AiItemId.of(id)?.toString() ?: throw SiriFailure(Reason.NOT_FOUND)
        val answer =
            ask("open_item", meant.library(), granted = grantedFor(meant)) {
                put("id", meant)
                put("limit", 1)
            }
        // A link can name an album by the list of its songs, and the answer has the album's own id.
        return SiriItem(answer.text("id") ?: meant, answer.title(), answer.by())
    }

    override suspend fun playlists(): List<SiriItem> =
        ask("library", AiToolAccess.LIBRARY) {
            put("kind", "my_playlists")
            put("limit", 100)
        }.items()

    override suspend fun play(id: String, shuffle: Boolean, repeat: Boolean): SiriItem? {
        val answer =
            ask("play", id.library(), granted = grantedFor(id)) {
                put("ids", texts(listOf(id)))
                put("shuffle", shuffle)
            }
        if (repeat) setRepeat(if (id.isSong()) "one" else "all")
        return (answer["playing"] as? JsonObject)?.toItem()
    }

    override suspend fun resume(shuffle: Boolean, repeat: Boolean): SiriItem? {
        checkSwitches(AiToolAccess.PLAY)
        // Not the tool: a queue that is only saved is not in the player yet when Siri has just started the app.
        if (!withContext(Dispatchers.Main) { handler.restoreQueueAndPlay() }) throw SiriFailure(Reason.NO_QUEUE)
        if (shuffle) control("shuffle") { put("value", true) }
        if (repeat) setRepeat("all")
        return playing()
    }

    override suspend fun radio(): SiriItem? {
        val seed = nowPlaying().id
        return (ask("start_radio") { put("ids", texts(listOf(seed))) }["playing"] as? JsonObject)?.toItem()
    }

    override suspend fun pause() = control("pause")

    override suspend fun next() = control("next")

    override suspend fun previous() = control("previous")

    override suspend fun sleep(minutes: Int) =
        control("sleep") {
            if (minutes > 0) put("value", buildJsonObject { put("minutes", minutes) }) else put("value", "off")
        }

    private suspend fun setRepeat(what: String) = control("repeat") { put("value", what) }

    private suspend fun control(action: String, more: JsonObjectBuilder.() -> Unit = {}) {
        ask("playback_control") {
            put("action", action)
            more()
        }
    }

    override suspend fun nowPlaying(): SiriItem = playing() ?: throw SiriFailure(Reason.NOTHING_PLAYING)

    private suspend fun playing(): SiriItem? = (ask("now_playing") { put("upcoming", 0) }["song"] as? JsonObject)?.toItem()

    override suspend fun queue(id: String, next: Boolean) {
        val added = songsOf(id)
        ask("edit_queue") {
            put("action", if (next) "add_next" else "add")
            put("ids", texts(added))
        }
    }

    override suspend fun save(id: String, saved: Boolean) {
        ask("save_item", AiToolAccess.SAVE) {
            put("id", id)
            put("saved", saved)
        }
    }

    override suspend fun dislike(id: String) {
        checkSwitches(AiToolAccess.SAVE)
        val song = AiItemId.of(id)?.takeIf { it.kind == AiItemId.Kind.SONG }?.value ?: throw SiriFailure(Reason.FAILED)
        // As the song's own menu does it: the player is told first, for "Skip disliked songs".
        handler.onSongDisliked(song)
        if (songs.addToYouTubeDisliked(song).firstOrNull() != 200) throw SiriFailure(Reason.FAILED)
    }

    override suspend fun unrate(id: String) {
        checkSwitches(AiToolAccess.SAVE)
        val song = AiItemId.of(id)?.takeIf { it.kind == AiItemId.Kind.SONG }?.value ?: return save(id, saved = false)
        val row = songs.getSongById(song).firstOrNull()
        if (row?.liked == true) {
            save(id, saved = false)
            // It can be liked here and disliked on YouTube.
            if (row.likeStatus != YouTubeLikeStatus.DISLIKE.name) return
        }
        // Whatever the row says: a song disliked without ever being played has none.
        if (songs.removeFromYouTubeLiked(song).firstOrNull() != 200) throw SiriFailure(Reason.FAILED)
    }

    override suspend fun addToPlaylist(playlist: String, id: String): Boolean {
        checkSwitches(AiToolAccess.PLAYLISTS)
        val added = songsOf(id)
        val answer =
            // Siri has named the song and the playlist to the user, and was told to go on.
            ask("edit_playlist", AiToolAccess.PLAYLISTS, agreed = true) {
                put("action", "add")
                put("id", playlist)
                put("ids", texts(added))
            }
        return answer.whole("added") + answer.whole("still_going") > 0
    }

    /** The songs of an album, a playlist or an artist, a hundred at most, or the song itself. */
    private suspend fun songsOf(id: String): List<String> {
        if (id.isSong()) return listOf(id)
        val opened =
            ask("open_item", id.library(), granted = grantedFor(id)) {
                put("id", id)
                put("limit", SONGS_AT_ONCE)
            }
        // An artist's page has its songs beside the albums, everything else has nothing but songs.
        return (if ("songs" in opened) opened.items("songs") else opened.items())
            .map { it.id }
            .filter { it.isSong() }
            .ifEmpty { throw SiriFailure(Reason.EMPTY) }
    }

    private suspend fun checkSwitches(needs: AiToolAccess = AiToolAccess.LISTEN) {
        val now = tools.settings.first().of(AiCaller.OUTSIDE)
        if (!now.enabled) throw SiriFailure(Reason.OFF)
        if (!now.allows(needs)) throw SiriFailure(Reason.NOT_TICKED)
    }

    /**
     * What the user has asked for in person needs no switch to be played: Replay Mix by its name, or a playlist of YouTube's
     * by its link or out of a shortcut made long ago. Siri is told no more than its name and the song that starts.
     */
    private fun grantedFor(id: String): Set<AiToolAccess> =
        when (AiItemId.of(id)?.kind) {
            AiItemId.Kind.LIBRARY -> setOf(AiToolAccess.LIBRARY, AiToolAccess.HISTORY)
            AiItemId.Kind.PLAYLIST -> setOf(AiToolAccess.LIBRARY)
            else -> emptySet()
        }

    private suspend fun ask(
        tool: String,
        needs: AiToolAccess = AiToolAccess.LISTEN,
        granted: Set<AiToolAccess> = emptySet(),
        agreed: Boolean = false,
        arguments: JsonObjectBuilder.() -> Unit,
    ): JsonObject {
        checkSwitches(needs)
        val answer = tools.call(tool, buildJsonObject(arguments), CALLER, granted = granted, agreed = agreed)
        if (answer.isError) {
            throw SiriFailure(
                when {
                    // The main switch is on, so it is something that is not ticked.
                    answer.text.startsWith(NOT_ALLOWED) -> Reason.NOT_TICKED
                    answer.text == NO_SONGS -> Reason.EMPTY
                    answer.text == NOTHING_PLAYING -> Reason.NOTHING_PLAYING
                    answer.text == DOWNLOADED_ONLY -> Reason.DOWNLOADED_ONLY
                    answer.text == NO_ANSWER -> Reason.UNREACHABLE
                    answer.text == ROOM_GUEST -> Reason.GUEST
                    else -> Reason.FAILED
                },
            )
        }
        return Json.parseToJsonElement(answer.text) as JsonObject
    }

    private fun AiLibraryList.toItem() = SiriItem(AiItemId(AiItemId.Kind.LIBRARY, word).toString(), title)

    private fun String.isSong() = startsWith("${AiItemId.Kind.SONG.word}:")

    /** What opening it needs beside the tool itself. */
    private fun String.library() = if (startsWith("${AiItemId.Kind.MY_PLAYLIST.word}:")) AiToolAccess.LIBRARY else AiToolAccess.LISTEN

    private fun JsonObject.items(name: String = "items"): List<SiriItem> =
        (get(name) as? JsonArray).orEmpty().mapNotNull { (it as? JsonObject)?.toItem() }

    private fun JsonObject.toItem(): SiriItem? = text("id")?.let { SiriItem(it, title(), by()) }

    private fun JsonObject.title() = text("title") ?: text("name").orEmpty()

    private fun JsonObject.by() =
        text("by") ?: (get("artists") as? JsonArray).orEmpty().mapNotNull { (it as? JsonPrimitive)?.contentOrNull }.joinToString()

    private fun JsonObject.text(name: String) = (get(name) as? JsonPrimitive)?.contentOrNull

    private fun JsonObject.whole(name: String) = (get(name) as? JsonPrimitive)?.intOrNull ?: 0
}
