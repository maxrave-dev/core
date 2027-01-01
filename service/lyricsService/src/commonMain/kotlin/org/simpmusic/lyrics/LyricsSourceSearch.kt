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

package org.simpmusic.lyrics

import com.maxrave.domain.utils.trackMatchScore
import io.ktor.client.call.body
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsText
import kotlinx.serialization.json.Json
import org.simpmusic.lyrics.domain.Lyrics
import org.simpmusic.lyrics.models.response.KuGouLyricsFileResponse
import org.simpmusic.lyrics.models.response.KuGouLyricsSearchResponse
import org.simpmusic.lyrics.models.response.KuGouSongSearchResponse
import org.simpmusic.lyrics.models.response.LrcRedSearchResponse
import org.simpmusic.lyrics.models.response.LrclibObject
import org.simpmusic.lyrics.models.response.NetEaseLyricsResponse
import org.simpmusic.lyrics.models.response.NetEaseSearchResponse
import org.simpmusic.lyrics.parser.parseKuGouFile
import org.simpmusic.lyrics.parser.parseLrclibLyrics
import org.simpmusic.lyrics.parser.parseNetEaseLines
import org.simpmusic.lyrics.parser.parseNetEaseWords
import org.simpmusic.lyrics.parser.parseTtmlLyrics
import org.simpmusic.lyrics.parser.toLyrics
import org.simpmusic.lyrics.parser.withoutCredits
import kotlin.coroutines.cancellation.CancellationException
import kotlin.io.encoding.Base64
import kotlin.io.encoding.ExperimentalEncodingApi
import kotlin.math.abs

/**
 * The song whose lyrics are wanted.
 *
 * With [exact] only the song itself counts, by the rule every source follows ([trackMatchScore], and a
 * length within 3 seconds), and the first copy ends the search. Without it the user is choosing: the closest
 * few come back, whatever they are called.
 */
data class LyricsSearch(
    val title: String,
    val artist: String,
    val durationSeconds: Int?,
    val exact: Boolean,
)

/** A copy of some song's lyrics, with the song as its source names it. */
data class FoundLyrics(
    val title: String,
    val artist: String,
    val durationSeconds: Int?,
    val lyrics: Lyrics,
)

internal class LyricsSourceSearch(
    private val service: SimpMusicLyrics,
) {
    private val json =
        Json {
            ignoreUnknownKeys = true
            isLenient = true
            coerceInputValues = true
        }

    suspend fun lrcRed(search: LyricsSearch): List<FoundLyrics> {
        val answer = service.searchLrcRed("${search.title} ${search.artist}".trim()).textOrNull() ?: return emptyList()
        val results =
            json.decodeFromString<LrcRedSearchResponse>(answer).results.filter {
                it.lyricsUrl?.startsWith("https://lrc.red/") == true && (it.timingType == "word" || it.timingType == "line")
            }
        val ranked = search.rank(results) { SongLabel(it.trackName.orEmpty(), it.artistName.orEmpty().splitArtists(), it.duration) }
        return search.load(if (search.exact) ranked.sortedByDescending { it.timingType == "word" } else ranked) { result ->
            val ttml = service.fetchLrcRedLyrics(result.lyricsUrl.orEmpty()).textOrNull() ?: return@load null
            val lyrics = parseTtmlLyrics(ttml).takeUnless { it.lyrics?.lines.isNullOrEmpty() } ?: return@load null
            FoundLyrics(
                title = result.trackName.orEmpty(),
                artist = result.artistName.orEmpty(),
                durationSeconds = result.duration?.toInt(),
                lyrics = lyrics.copy(id = result.id),
            )
        }
    }

    @OptIn(ExperimentalEncodingApi::class)
    suspend fun kuGou(search: LyricsSearch): List<FoundLyrics> {
        // KuGou finds nothing for "Song (feat. Someone)", so the bracketed part stays out of the question.
        val title = search.title.replace(BRACKETED, " ").trim().ifEmpty { search.title }
        val answer = service.searchKuGouSongs("$title ${search.artist}".trim()).textOrNull() ?: return emptyList()
        val songs =
            json
                .decodeFromString<KuGouSongSearchResponse>(answer)
                .data
                ?.info
                .orEmpty()
                .filter { it.hash.isNotEmpty() }
        return search.load(search.rank(songs) { SongLabel(it.songname, it.singername.splitArtists(), it.duration.toDouble()) }) { song ->
            val candidate =
                service
                    .searchKuGouLyrics(song.hash, song.duration * 1_000L)
                    .textOrNull()
                    ?.let { json.decodeFromString<KuGouLyricsSearchResponse>(it) }
                    ?.candidates
                    ?.firstOrNull() ?: return@load null
            val content =
                service
                    .downloadKuGouLyrics(candidate.id, candidate.accesskey)
                    .textOrNull()
                    ?.let { json.decodeFromString<KuGouLyricsFileResponse>(it) }
                    ?.content
                    ?.takeIf { it.isNotEmpty() } ?: return@load null
            val file = parseKuGouFile(Base64.decode(content)) ?: return@load null
            // A recording can be filed with another one's lyrics: a search for Adele's "Skyfall" was answered
            // with a tribute band's file. The file says which recording it was timed to.
            if (search.exact && file.title.isNotBlank() && trackMatchScore(search.title, emptyList(), file.title, emptyList()) <= 0f) {
                return@load null
            }
            val lines = file.lines.withoutCredits(titleLineOf = listOf(file.title, file.artist, song.songname)) ?: return@load null
            FoundLyrics(
                title = file.title.ifBlank { song.songname },
                artist = file.artist.ifBlank { song.singername },
                durationSeconds = song.duration,
                lyrics = lines.toLyrics(candidate.id, wordByWord = true),
            )
        }
    }

    suspend fun netEase(search: LyricsSearch): List<FoundLyrics> {
        val answer = service.searchNetEaseSongs("${search.title} ${search.artist}".trim()).textOrNull() ?: return emptyList()
        val songs =
            json
                .decodeFromString<NetEaseSearchResponse>(answer)
                .result
                ?.songs
                .orEmpty()
        val ranked = search.rank(songs) { song -> SongLabel(song.name, song.artists.mapNotNull { it.name }, song.durationMs / 1_000.0) }
        return search.load(ranked) { song ->
            val file = service.fetchNetEaseLyrics(song.id).textOrNull()?.let { json.decodeFromString<NetEaseLyricsResponse>(it) } ?: return@load null
            val lyrics =
                file.yrc
                    ?.lyric
                    ?.let(::parseNetEaseWords)
                    ?.withoutCredits()
                    ?.toLyrics(song.id.toString(), wordByWord = true)
                    ?: file.lrc
                        ?.lyric
                        ?.let(::parseNetEaseLines)
                        ?.withoutCredits()
                        ?.toLyrics(song.id.toString(), wordByWord = false)
                    ?: return@load null
            FoundLyrics(
                title = song.name,
                artist = song.artists.mapNotNull { it.name }.joinToString(", "),
                durationSeconds = (song.durationMs / 1_000L).toInt(),
                lyrics = lyrics,
            )
        }
    }

    /** LRCLIB's answer already holds the lyrics of every record, so nothing more is asked for. */
    suspend fun lrclib(search: LyricsSearch): List<FoundLyrics> {
        val records = service.searchLrclibLyrics(q_track = search.title, q_artist = search.artist).body<List<LrclibObject>>()
        val ranked =
            search.rank(records) { record ->
                SongLabel(record.trackName ?: record.name, record.artistName.orEmpty().splitArtists(), record.duration.toDouble())
            }
        return ranked
            .mapNotNull { record ->
                parseLrclibLyrics(record)?.let { lyrics ->
                    FoundLyrics(
                        title = record.trackName ?: record.name,
                        artist = record.artistName.orEmpty(),
                        durationSeconds = record.duration.toInt(),
                        lyrics = lyrics.copy(id = record.id.toString()),
                    )
                }
            }.take(MAX_LRCLIB_RECORDS)
    }

    private class SongLabel(
        val title: String,
        val artists: List<String>,
        val durationSeconds: Double?,
    )

    /** Closest first: by name, then by length. */
    private fun <T> LyricsSearch.rank(
        results: List<T>,
        label: (T) -> SongLabel,
    ): List<T> =
        results
            .mapNotNull { result ->
                val song = label(result)
                val score = trackMatchScore(title, listOf(artist).filter { it.isNotBlank() }, song.title, song.artists)
                val wanted = durationSeconds?.takeIf { it > 0 }
                val gap = if (wanted == null || song.durationSeconds == null) 0.0 else abs(song.durationSeconds - wanted)
                if (exact && (score <= 0f || gap > DURATION_TOLERANCE_SECONDS)) null else Triple(result, score, gap)
            }.sortedWith(compareByDescending<Triple<T, Float, Double>> { it.second }.thenBy { it.third })
            .map { it.first }

    private suspend fun <T> LyricsSearch.load(
        ranked: List<T>,
        fetch: suspend (T) -> FoundLyrics?,
    ): List<FoundLyrics> {
        val found = ArrayList<FoundLyrics>()
        var failure: Exception? = null
        for (result in ranked.take(MAX_LOOKUPS)) {
            try {
                fetch(result)?.let { found.add(it) }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                // One copy that cannot be read does not hide the others.
                failure = error
            }
            if (exact && found.isNotEmpty()) break
        }
        // With nothing but failures the source failed, which is not the same as having no lyrics.
        if (found.isEmpty()) failure?.let { throw it }
        return found
    }

    private fun String.splitArtists(): List<String> = split('、', ',', '&', '/').map { it.trim() }

    /** Null for "nothing here"; any other refusal is an error of the source. */
    private suspend fun HttpResponse.textOrNull(): String? =
        when (status.value) {
            in 200..299 -> bodyAsText()
            404 -> null
            else -> throw IllegalStateException("${call.request.url.host} answered ${status.value}")
        }

    private companion object {
        const val DURATION_TOLERANCE_SECONDS = 3.0

        /** Songs whose lyrics are fetched from one source in one search. */
        const val MAX_LOOKUPS = 3
        const val MAX_LRCLIB_RECORDS = 6
        val BRACKETED = Regex("[(（\\[][^)）\\]]*[)）\\]]")
    }
}
