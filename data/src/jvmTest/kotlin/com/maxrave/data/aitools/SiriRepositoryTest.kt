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

import com.maxrave.domain.data.entities.SongEntity
import com.maxrave.domain.data.model.aitools.AiCaller
import com.maxrave.domain.data.model.aitools.AiTool
import com.maxrave.domain.data.model.aitools.AiToolAccess
import com.maxrave.domain.data.model.aitools.AiToolAnswer
import com.maxrave.domain.data.model.aitools.AiToolUse
import com.maxrave.domain.data.model.aitools.AiToolView
import com.maxrave.domain.data.model.aitools.AiToolsSettings
import com.maxrave.domain.data.model.siri.SiriFailure
import com.maxrave.domain.data.model.siri.SiriFailure.Reason
import com.maxrave.domain.data.model.siri.SiriItem
import com.maxrave.domain.mediaservice.handler.MediaPlayerHandler
import com.maxrave.domain.repository.AiToolsRepository
import com.maxrave.domain.repository.SongRepository
import java.lang.reflect.Proxy
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject

/** What Siri asks, against tools that answer what each test tells them to; a call they do not expect fails the test. */
class SiriRepositoryTest {
    private val calls = mutableListOf<String>()
    private val answers = mutableMapOf<String, AiToolAnswer>()
    private val switches = MutableStateFlow(LIBRARY)
    private var hasQueue = true
    private var youTube = 200
    private var song: SongEntity? = null

    private val tools =
        object : AiToolsRepository {
            override val settings: Flow<AiToolsSettings> = switches
            override val uses = MutableSharedFlow<AiToolUse>()
            override val views = MutableSharedFlow<AiToolView>()
            override val reordered = MutableSharedFlow<Long>()

            override fun tools(caller: AiCaller) = flowOf(emptyList<AiTool>())

            override suspend fun update(change: (AiToolsSettings) -> AiToolsSettings) = error("Nobody turns a switch here")

            override suspend fun call(
                name: String,
                arguments: JsonObject,
                caller: String,
                from: AiCaller,
                stillOpen: () -> Boolean,
                granted: Set<AiToolAccess>,
                agreed: Boolean,
                extendsQueue: Boolean,
                onAdded: (done: Int, total: Int) -> Unit,
            ): AiToolAnswer {
                // Siri has asked before it changes a playlist, and nothing else is a change that is shown.
                assertEquals(name == "edit_playlist", agreed, name)
                calls += "$name $arguments" + if (granted.isEmpty()) "" else " with $granted"
                val kind = arguments["kind"]?.toString()?.trim('"')
                return answers["$name $kind"] ?: answers[name] ?: error("Unexpected call: $name $arguments")
            }
        }

    private inline fun <reified T : Any> fake(crossinline answer: (name: String, args: List<Any?>) -> Any?): T =
        Proxy.newProxyInstance(T::class.java.classLoader, arrayOf(T::class.java)) { _, method, args -> answer(method.name, args.orEmpty().toList()) } as T

    private val siri =
        SiriRepositoryImpl(
            tools,
            fake<MediaPlayerHandler> { name, args ->
                when (name) {
                    "restoreQueueAndPlay" -> hasQueue
                    "onSongDisliked" -> calls.add("told ${args[0]}").let { }
                    else -> error("Unexpected call: $name")
                }
            },
            fake<SongRepository> { name, args ->
                when (name) {
                    "addToYouTubeDisliked" -> flowOf(youTube)
                    "removeFromYouTubeLiked" -> flowOf(youTube).also { calls += "cleared ${args[0]}" }
                    "getSongById" -> flowOf(song)
                    else -> error("Unexpected call: $name")
                }
            },
        )

    private val hello = """{"id":"song:aaaaaaaaaaa","title":"Hello","artists":["Adele"]}"""

    private fun answer(tool: String, json: String) = answers.set(tool, AiToolAnswer(json))

    private fun items(vararg items: String) = """{"items":[${items.joinToString()}]}"""

    private fun ask(work: suspend () -> Unit) = runBlocking { work() }

    private fun refused(reason: Reason, work: suspend () -> Unit) = assertEquals(reason, assertFailsWith<SiriFailure> { ask(work) }.reason)

    @Test
    fun `nothing is asked of the tools while Siri is off`() {
        switches.value = LIBRARY.copy(isOutsideOn = false)
        refused(Reason.OFF) { siri.find("Hello") }
        refused(Reason.OFF) { siri.resume() }
        refused(Reason.OFF) { siri.dislike("song:aaaaaaaaaaa") }
        assertTrue(calls.isEmpty())
    }

    @Test
    fun `the library has a switch of its own`() {
        switches.value = LISTEN
        answer("search songs", items(hello))
        refused(Reason.NOT_TICKED) { siri.save("song:aaaaaaaaaaa", saved = true) }
        refused(Reason.NOT_TICKED) { siri.playlists() }
        refused(Reason.NOT_TICKED) { siri.play("my_playlist:7", shuffle = false, repeat = false) }
        refused(Reason.NOT_TICKED) { siri.addToPlaylist("my_playlist:7", "song:aaaaaaaaaaa") }
        // Music is still found, without a look at the playlists.
        ask { assertEquals(SiriItem("song:aaaaaaaaaaa", "Hello", "Adele"), siri.find("Hello")) }
        assertEquals(1, calls.size)
    }

    @Test
    fun `an own playlist of that name comes first, however it is asked for`() {
        answer("library my_playlists", items("""{"id":"my_playlist:7","title":"Buổi tối"}""", """{"id":"my_playlist:8","title":"Buổi tối mưa"}"""))
        ask {
            for (words in listOf("buổi tối", "Buoi Toi", "playlist Buổi tối của tôi", "my Buổi tối playlist", "danh sách phát buổi tối", "danh sách phát của tôi Buổi tối", "playlist Buổi tối của anh", "danh sách phát của em Buổi tối")) {
                assertEquals("my_playlist:7", siri.find(words)?.id, words)
            }
        }
        assertTrue(calls.all { it.startsWith("library") })
    }

    @Test
    fun `the lists of the Library are known by their names, and a song that only sounds like one is not`() {
        answer("library my_playlists", items())
        answer("search songs", items(hello))
        val names =
            mapOf(
                "library:replay_mix" to listOf("Replay Mix", "my Replay Mix", "replay mix của tôi", "Replay Mix trong SimpMusic cho anh", "phần Replay Mix ở trong library á"),
                "library:liked_songs" to listOf("Favorites", "Favorite trong library của SimpMusic", "mục Yêu thích trong thư viện", "favorites from my library", "my liked songs", "nhạc yêu thích", "Yêu thích", "bài hát được yêu thích của tôi"),
                "library:downloaded_songs" to listOf("downloaded music", "Download", "nhạc đã tải", "danh sách phát đã tải xuống"),
                "library:most_played" to listOf("most played", "bài nghe nhiều nhất"),
            )
        ask {
            for ((id, spoken) in names) for (words in spoken) assertEquals(id, siri.find(words)?.id, words)
            for (words in listOf("My Favorite Things", "Favorite Song", "My Favorite Things trên SimpMusic", "Replay", "Liked by nobody")) assertEquals("song:aaaaaaaaaaa", siri.find(words)?.id, words)
            // One the user made under such a name is meant before the app's own.
            answer("library my_playlists", items("""{"id":"my_playlist:7","title":"Favorites"}"""))
            assertEquals("my_playlist:7", siri.find("favorites")?.id)
        }
    }

    @Test
    fun `where to look is no part of what to look for`() {
        answer("library my_playlists", items("""{"id":"my_playlist:7","title":"Chill"}""", """{"id":"my_playlist:8","title":"Chill buổi tối"}"""))
        answer("search songs", items(hello))
        ask {
            assertEquals("my_playlist:7", siri.find("Chill trên SimpMusic")?.id)
            // To the letter first, as the shorter name can be there too.
            answer("library my_playlists", items("""{"id":"my_playlist:1","title":"Night"}""", """{"id":"my_playlist:2","title":"The Night"}"""))
            assertEquals("my_playlist:2", siri.find("playlist The Night")?.id)
            assertEquals("my_playlist:1", siri.find("my playlist Night")?.id)
            // A name can have such a word in it.
            answer("library my_playlists", items("""{"id":"my_playlist:3","title":"Sessions"}""", """{"id":"my_playlist:4","title":"The Library Sessions"}""", """{"id":"my_playlist:5","title":"Night at the Library"}"""))
            for (words in listOf("playlist The Library Sessions in SimpMusic", "The Library Sessions", "phần The Library Sessions trong thư viện á")) assertEquals("my_playlist:4", siri.find(words)?.id, words)
            for (words in listOf("Night at the Library", "playlist Night at the Library on SimpMusic")) assertEquals("my_playlist:5", siri.find(words)?.id, words)
            answer("library my_playlists", items("""{"id":"my_playlist:7","title":"Chill"}""", """{"id":"my_playlist:8","title":"Chill buổi tối"}"""))
            // To the letter before a word is taken for the asking.
            answer("library my_playlists", items("""{"id":"my_playlist:1","title":"Workout"}""", """{"id":"my_playlist:2","title":"Workout Playlist"}"""))
            for (words in listOf("Workout Playlist", "workout playlist trên SimpMusic", "playlist Workout Playlist", "my playlist Workout Playlist")) assertEquals("my_playlist:2", siri.find(words)?.id, words)
            assertEquals("my_playlist:1", siri.find("playlist Workout")?.id)
            answer("library my_playlists", items("""{"id":"my_playlist:7","title":"Chill"}""", """{"id":"my_playlist:8","title":"Chill buổi tối"}"""))
            // Whose it is belongs to a song's name.
            answer("library my_playlists", items("""{"id":"my_playlist:1","title":"Vợ"}"""))
            assertEquals("song:aaaaaaaaaaa", siri.find("Vợ của anh")?.id)
            assertEquals("my_playlist:1", siri.find("playlist Vợ của anh")?.id)
            answer("library my_playlists", items("""{"id":"my_playlist:7","title":"Chill"}""", """{"id":"my_playlist:8","title":"Chill buổi tối"}"""))
            // Said to be in the library, a name among other words is enough, and the longest one is meant.
            assertEquals("my_playlist:8", siri.find("cái Chill buổi tối đó trong thư viện của SimpMusic")?.id)
            calls.clear()
            siri.find("Hello Adele trên SimpMusic")
            assertEquals("""search {"query":"Hello Adele","kind":"songs","limit":1}""", calls.last())
        }
        // Without the switch it cannot tell what is in the library, and says so in the place of playing something else.
        switches.value = LISTEN
        refused(Reason.NOT_TICKED) { siri.find("Chill trong library") }
        // A library in a song's name is not the user's.
        ask { for (words in listOf("Library of Congress", "At the Library", "At the Library trên SimpMusic")) assertEquals("song:aaaaaaaaaaa", siri.find(words)?.id, words) }
        assertEquals("""search {"query":"At the Library","kind":"songs","limit":1}""", calls.last())
    }

    @Test
    fun `asking for a list of the Library is leave to play it, and for nothing else`() {
        switches.value = LISTEN
        answer("play", """{"playing":$hello}""")
        answer("open_item", """{"title":"Replay Mix","items":[$hello]}""")
        answer("edit_queue", """{"done":true}""")
        ask {
            siri.play("library:replay_mix", shuffle = false, repeat = false)
            siri.queue("library:replay_mix", next = true)
            siri.play("song:aaaaaaaaaaa", shuffle = false, repeat = false)
            siri.play("playlist:PL1", shuffle = false, repeat = false)
        }
        assertEquals(
            listOf(
                """play {"ids":["library:replay_mix"],"shuffle":false} with [LIBRARY, HISTORY]""",
                """open_item {"id":"library:replay_mix","limit":100} with [LIBRARY, HISTORY]""",
                """edit_queue {"action":"add_next","ids":["song:aaaaaaaaaaa"]}""",
                """play {"ids":["song:aaaaaaaaaaa"],"shuffle":false}""",
                """play {"ids":["playlist:PL1"],"shuffle":false} with [LIBRARY]""",
            ),
            calls,
        )
        ask { assertEquals("Replay Mix", siri.item("library:replay_mix").title) }
        switches.value = AiToolsSettings()
        refused(Reason.OFF) { siri.play("library:replay_mix", shuffle = false, repeat = false) }
    }

    @Test
    fun `what the words name decides what is looked for`() {
        answer("library my_playlists", items())
        answer("search songs", items(hello))
        answer("search artists", items("""{"id":"artist:UCa","name":"Adele"}"""))
        answer("search albums", items("""{"id":"album:MPREa","title":"25","by":"Adele"}"""))
        answer("search playlists", items("""{"id":"playlist:RDa","title":"Chill"}"""))
        ask {
            assertEquals("song:aaaaaaaaaaa", siri.find("Hello Adele")?.id)
            assertEquals("artist:UCa", siri.find("adele")?.id)
            assertEquals("album:MPREa", siri.find("album 25")?.id)
            assertEquals("playlist:RDa", siri.find("chill playlist")?.id)
            answer("search songs", items("""{"id":"song:bbbbbbbbbbb","title":"Adele","artists":["Adele"]}"""))
            assertEquals("song:bbbbbbbbbbb", siri.find("Adele")?.id)
            answer("search songs", items())
            assertNull(siri.find("zzzz"))
        }
    }

    @Test
    fun `a link is known by the id it holds`() {
        answer("open_item", hello)
        ask { assertEquals("song:aaaaaaaaaaa", siri.item("https://music.youtube.com/watch?v=aaaaaaaaaaa&list=PLx").id) }
        // An album's link names the list of its songs.
        answer("open_item", """{"id":"album:MPREa","title":"25","by":"Adele","items":[$hello]}""")
        ask { assertEquals(SiriItem("album:MPREa", "25", "Adele"), siri.item("https://music.youtube.com/playlist?list=OLAK5uy_a")) }
        refused(Reason.NOT_FOUND) { siri.item("https://example.org/watch?v=aaaaaaaaaaa") }
    }

    @Test
    fun `playing tells the song, and repeats one song or the whole list`() {
        answer("play", """{"playing":$hello}""")
        answer("playback_control", """{"done":true}""")
        ask {
            assertEquals("Hello", siri.play("song:aaaaaaaaaaa", shuffle = false, repeat = true)?.title)
            siri.play("album:MPREa", shuffle = true, repeat = true)
        }
        assertEquals(
            listOf(
                """play {"ids":["song:aaaaaaaaaaa"],"shuffle":false}""",
                """playback_control {"action":"repeat","value":"one"}""",
                """play {"ids":["album:MPREa"],"shuffle":true}""",
                """playback_control {"action":"repeat","value":"all"}""",
            ),
            calls,
        )
    }

    @Test
    fun `going on needs a queue`() {
        answer("now_playing", """{"state":"playing","song":$hello}""")
        answer("playback_control", """{"done":true}""")
        ask {
            assertEquals("Hello", siri.resume()?.title)
            assertEquals(1, calls.size)
            siri.resume(shuffle = true, repeat = true)
        }
        assertEquals(listOf("""playback_control {"action":"shuffle","value":true}""", """playback_control {"action":"repeat","value":"all"}"""), calls.drop(1).take(2))
        hasQueue = false
        refused(Reason.NO_QUEUE) { siri.resume() }
    }

    @Test
    fun `the sleep timer is set in minutes, and 0 ends it`() {
        answer("playback_control", """{"done":true}""")
        ask {
            siri.sleep(30)
            siri.sleep(0)
        }
        assertEquals(listOf("""playback_control {"action":"sleep","value":{"minutes":30}}""", """playback_control {"action":"sleep","value":"off"}"""), calls)
    }

    @Test
    fun `an album or an artist is added song by song`() {
        answer("edit_queue", """{"done":true}""")
        answer("open_item", """{"title":"25","items":[$hello]}""")
        ask { siri.queue("album:MPREa", next = true) }
        assertEquals("""edit_queue {"action":"add_next","ids":["song:aaaaaaaaaaa"]}""", calls.last())
        answer("open_item", """{"name":"Adele","songs":[$hello],"albums":[{"id":"album:MPREa","title":"25"}]}""")
        ask { siri.queue("artist:UCa", next = false) }
        assertEquals("""edit_queue {"action":"add","ids":["song:aaaaaaaaaaa"]}""", calls.last())
        answer("open_item", """{"title":"25","items":[]}""")
        refused(Reason.EMPTY) { siri.queue("album:MPREa", next = false) }
    }

    @Test
    fun `a playlist that has the song already is told apart`() {
        ask {
            answer("edit_playlist", """{"added":1}""")
            assertTrue(siri.addToPlaylist("my_playlist:7", "song:aaaaaaaaaaa"))
            answer("edit_playlist", """{"added":0,"still_going":3}""")
            assertTrue(siri.addToPlaylist("my_playlist:7", "song:aaaaaaaaaaa"))
            answer("edit_playlist", """{"added":0,"already_there":["song:aaaaaaaaaaa"]}""")
            assertFalse(siri.addToPlaylist("my_playlist:7", "song:aaaaaaaaaaa"))
        }
    }

    @Test
    fun `a dislike goes to YouTube, and a refusal there is told`() {
        ask { siri.dislike("song:aaaaaaaaaaa") }
        assertEquals(listOf("told aaaaaaaaaaa"), calls)
        youTube = 401
        refused(Reason.FAILED) { siri.dislike("song:aaaaaaaaaaa") }
        refused(Reason.FAILED) { siri.dislike("album:MPREa") }
    }

    @Test
    fun `a like is taken back here, and any other rating on YouTube`() {
        answer("save_item", """{"saved":false}""")
        val row = SongEntity(videoId = "aaaaaaaaaaa", duration = "3:20", durationSeconds = 200, isAvailable = true, isExplicit = false, likeStatus = "DISLIKE", title = "Hello", videoType = "", resultType = null, category = null)
        song = row
        ask { siri.unrate("song:aaaaaaaaaaa") }
        assertEquals(listOf("cleared aaaaaaaaaaa"), calls)
        // One that was never played here has no row.
        song = null
        ask { siri.unrate("song:bbbbbbbbbbb") }
        assertEquals("cleared bbbbbbbbbbb", calls.last())
        song = row.copy(likeStatus = "INDIFFERENT", liked = true)
        ask {
            siri.unrate("song:aaaaaaaaaaa")
            siri.unrate("album:MPREa")
        }
        assertEquals(listOf("""save_item {"id":"song:aaaaaaaaaaa","saved":false}""", """save_item {"id":"album:MPREa","saved":false}"""), calls.drop(2))
        // Liked here and disliked there: both go.
        song = row.copy(liked = true)
        ask { siri.unrate("song:aaaaaaaaaaa") }
        assertEquals(listOf("""save_item {"id":"song:aaaaaaaaaaa","saved":false}""", "cleared aaaaaaaaaaa"), calls.takeLast(2))
    }

    @Test
    fun `every refusal of a tool has its reason`() {
        val reasons =
            mapOf(
                NOTHING_PLAYING to Reason.NOTHING_PLAYING,
                NO_SONGS to Reason.EMPTY,
                DOWNLOADED_ONLY to Reason.DOWNLOADED_ONLY,
                NO_ANSWER to Reason.UNREACHABLE,
                ROOM_GUEST to Reason.GUEST,
                "$NOT_ALLOWED. The user can turn it on" to Reason.NOT_TICKED,
                "There is no next song" to Reason.FAILED,
            )
        for ((words, reason) in reasons) {
            answers["playback_control"] = AiToolAnswer(words, isError = true)
            refused(reason) { siri.next() }
        }
        answer("now_playing", """{"state":"nothing"}""")
        refused(Reason.NOTHING_PLAYING) { siri.nowPlaying() }
        refused(Reason.NOTHING_PLAYING) { siri.radio() }
    }

    private companion object {
        val LISTEN = AiToolsSettings(isOutsideOn = true, ticked = setOf(AiToolAccess.PLAY, AiToolAccess.QUEUE, AiToolAccess.SOUND, AiToolAccess.OUTPUTS, AiToolAccess.VIEW))
        val LIBRARY =
            LISTEN.copy(ticked = LISTEN.ticked + setOf(AiToolAccess.LIBRARY, AiToolAccess.SAVE, AiToolAccess.PLAYLISTS))
    }
}
