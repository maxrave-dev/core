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

package com.maxrave.data.lyrics

import com.maxrave.domain.data.model.lyrics.LyricsSource
import com.maxrave.domain.data.model.metadata.Lyrics
import com.maxrave.domain.manager.DataStoreManager
import com.maxrave.domain.repository.LyricsCanvasRepository
import com.maxrave.domain.utils.Resource
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.withTimeoutOrNull

private const val SOURCE_TIMEOUT_MS = 12_000L

data class LyricsQuery(
    val videoId: String,
    val title: String,
    val artist: String,
    val artists: List<String> = emptyList(),
    val duration: Int? = null,
)

data class FoundLyrics(val lyrics: Lyrics, val translation: Lyrics? = null)

class SourceLyrics(
    private val settings: DataStoreManager,
    private val lyrics: LyricsCanvasRepository,
) {
    /** What [source] has for the song, null when that is nothing, too late, or a copy the user deleted. */
    suspend fun ask(source: LyricsSource, song: LyricsQuery): FoundLyrics? {
        val found = withTimeoutOrNull(SOURCE_TIMEOUT_MS) { loadLyrics(source, song) }
            ?.takeUnless { it.lyrics.lines.isNullOrEmpty() } ?: return null
        val id = found.lyrics.id
        return found.takeUnless { id != null && lyrics.isLyricsDeleted(song.videoId, source.name, id) }
    }

    suspend fun simpMusicTranslation(videoId: String, language: String): Lyrics? {
        val found = lyrics.getSimpMusicTranslatedLyrics(videoId, language).firstOrNull { it is Resource.Success }?.data
            ?: return null
        val id = found.id
        return found.takeUnless { id != null && lyrics.isLyricsDeleted(videoId, LyricsSource.SIMPMUSIC.name, id) }
    }

    private suspend fun loadLyrics(source: LyricsSource, song: LyricsQuery): FoundLyrics? {
        if (source == LyricsSource.YOUTUBE) {
            val captions =
                lyrics
                    .getYouTubeCaption(settings.youtubeSubtitleLanguage.first(), song.videoId, settings.youtubeAutoCaptions.first())
                    .firstOrNull()
                    ?.data ?: return null
            return FoundLyrics(captions.first, captions.second)
        }
        val asked =
            when (source) {
                LyricsSource.SIMPMUSIC -> lyrics.getSimpMusicLyrics(song.videoId)
                LyricsSource.SPOTIFY ->
                    lyrics.getSpotifyLyrics(settings, "${song.title} ${song.artist}", song.duration, song.title, song.artists)
                LyricsSource.LRCLIB -> lyrics.getLrclibLyricsData(song.artist, song.title, song.duration)
                LyricsSource.BETTER_LYRICS -> lyrics.getBetterLyrics(song.artist, song.title, song.duration)
                else -> lyrics.getLyricsFrom(source, song.title, song.artist, song.duration)
            }
        return asked.firstOrNull { it is Resource.Success }?.data?.let { FoundLyrics(it) }
    }
}
