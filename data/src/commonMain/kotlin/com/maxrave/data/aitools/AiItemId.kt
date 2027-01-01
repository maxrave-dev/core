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
import com.maxrave.domain.data.model.aitools.AiLibraryList
import com.maxrave.domain.utils.REPLAY_MIX_PLAYLIST_ID

/** What a tool names a thing by: `song:<id>`. The kind says what the id may be, so no other list can hide behind it. */
internal data class AiItemId(val kind: Kind, val value: String) {
    enum class Kind(val word: String, private val form: Regex) {
        SONG("song", Regex("[A-Za-z0-9_-]{11}")),
        ALBUM("album", Regex("MPRE[A-Za-z0-9_-]+")),
        ARTIST("artist", Regex("UC[A-Za-z0-9_-]+")),

        // MPSP alone would let in the account's own lists of episodes (MPSPSE, MPSPRDPN).
        PODCAST("podcast", Regex("MPSPPL[A-Za-z0-9_-]+")),
        PLAYLIST("playlist", Regex("(?!MPRE|MPSP|UC|FE)[A-Za-z0-9_-]+")),
        MY_PLAYLIST("my_playlist", Regex("[0-9]{1,18}")),

        /** A list the Library makes itself, by its [AiLibraryList]. */
        LIBRARY("library", Regex(AiLibraryList.entries.joinToString("|") { it.word })),
        ;

        fun of(value: String): AiItemId? {
            val bare = if (this == SONG) value else value.removePrefix("VL")
            return if (bare.length <= MAX_LENGTH && form.matches(bare)) AiItemId(this, bare) else null
        }
    }

    override fun toString() = "${kind.word}:$value"

    companion object {
        private const val MAX_LENGTH = 200

        fun of(text: String): AiItemId? {
            if ("://" in text) return ofLink(text)
            val word = text.substringBefore(':')
            return Kind.entries.firstOrNull { it.word == word }?.of(text.substringAfter(':', ""))
        }

        /**
         * What a link names, of YouTube's or of simpmusic.org. The path says it first: the link of a song that was shared
         * out of a playlist carries the playlist too, and is the song.
         */
        private fun ofLink(link: String): AiItemId? {
            val scheme = link.substringBefore("://").lowercase()
            if (scheme != "https" && scheme != "http") return null
            val address = link.substringAfter("://").substringBefore('#')
            val path = address.substringBefore('?').split('/').filter { it.isNotEmpty() }
            val query = address.substringAfter('?', "").split('&')
            val host = path.firstOrNull()?.lowercase()?.removePrefix("www.")

            // Of all that can be escaped an id has only these two.
            fun String?.unescaped() = orEmpty().replace("%5F", "_", ignoreCase = true).replace("%2D", "-", ignoreCase = true)

            fun value(name: String) = query.firstOrNull { it.startsWith("$name=") }?.substringAfter('=').unescaped()
            val page =
                when (host) {
                    "youtu.be" -> return Kind.SONG.of(path.getOrNull(1).unescaped())
                    "youtube.com", "m.youtube.com", "music.youtube.com" -> path.drop(1)
                    "simpmusic.org" -> path.drop(1).takeIf { it.firstOrNull() == "app" }.orEmpty().drop(1)
                    else -> return null
                }
            return when (page.firstOrNull()) {
                "watch" -> Kind.SONG.of(value("v"))
                "playlist" -> value("list").let { Kind.PLAYLIST.of(it) ?: Kind.PODCAST.of(it) }
                "channel", "c" -> Kind.ARTIST.of(page.getOrNull(1).unescaped())
                "album" -> Kind.ALBUM.of(value("id"))
                else -> null
            }
        }

        /** What a card on one of YouTube's pages leads to, by the only id it has. */
        fun ofCard(id: String): AiItemId? = Kind.ALBUM.of(id) ?: Kind.PODCAST.of(id) ?: Kind.ARTIST.of(id) ?: Kind.PLAYLIST.of(id)

        /** The list a queue plays from, null when no tool can open it. */
        fun ofQueue(playlistId: String): AiItemId? =
            when {
                playlistId == REPLAY_MIX_PLAYLIST_ID -> Kind.LIBRARY.of(AiLibraryList.REPLAY_MIX.word)
                playlistId.startsWith(LOCAL_PLAYLIST_ID) -> Kind.MY_PLAYLIST.of(playlistId.removePrefix(LOCAL_PLAYLIST_ID))
                else -> Kind.ALBUM.of(playlistId) ?: Kind.PODCAST.of(playlistId) ?: Kind.PLAYLIST.of(playlistId)
            }
    }
}
