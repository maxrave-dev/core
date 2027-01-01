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

package com.maxrave.data.search

import com.maxrave.data.parser.search.parseSearchSong
import com.maxrave.data.parser.search.parseSearchVideo
import com.maxrave.domain.data.model.browse.album.Track
import com.maxrave.domain.utils.toTrack
import com.maxrave.domain.utils.trackMatchScore
import com.maxrave.kotlinytmusicscraper.YouTube
import kotlin.math.abs

/** How far apart, in seconds, a source track and a YouTube Music result may run and still match. */
private const val MATCH_DURATION_TOLERANCE_SECONDS = 3

/** Finds a song that is known by its title and artists on YouTube Music: for an imported link file, and for an AI app's list. */
internal class SongFinder(
    private val searchSongs: suspend (query: String) -> Result<List<Track>>,
    private val searchVideos: suspend (query: String) -> Result<List<Track>>,
) {
    constructor(youTube: YouTube) : this(
        searchSongs = { query ->
            youTube.search(query, YouTube.SearchFilter.FILTER_SONG).mapCatching { result -> parseSearchSong(result).map { it.toTrack() } }
        },
        searchVideos = { query ->
            youTube.search(query, YouTube.SearchFilter.FILTER_VIDEO).mapCatching { result -> parseSearchVideo(result).map { it.toTrack() } }
        },
    )

    /**
     * Searches songs first and falls back to videos, since some tracks exist on YouTube Music only as
     * an upload. Success with null means searched and not found; failure means a search did not
     * complete. With [byArtist] a result that names no artist does not count, as nothing but its title
     * would speak for it. [seconds] is 0 when unknown.
     */
    suspend fun find(
        title: String,
        artistName: List<String>?,
        seconds: Int = 0,
        byArtist: Boolean = false,
    ): Result<Track?> {
        val query = listOfNotNull(title, artistName?.firstOrNull()).joinToString(" ")
        val artists = linkImportArtists(artistName)

        fun pick(found: List<Track>): Track? {
            val candidates = if (byArtist) found.filter { track -> track.artists.orEmpty().any { it.name.isNotBlank() } } else found
            return pickLinkImportMatch(title, artists, seconds, candidates)
        }

        val songs = searchSongs(query).getOrElse { return Result.failure(it) }
        pick(songs)?.let { return Result.success(it) }
        return searchVideos(query).map(::pick)
    }
}

/**
 * The artists of a link song as separate names. Spotify albums and Apple Music give the whole
 * credit as one string ("KAROL G, Judeline & rusowsky"), which [trackMatchScore] would compare as
 * one name and reject against a YouTube result crediting each artist on its own. Split the way the
 * LRCLIB matcher splits its artist field.
 */
internal fun linkImportArtists(artistName: List<String>?): List<String> =
    artistName
        .orEmpty()
        .flatMap { credit -> credit.split(',', '&') }
        .map { it.trim() }
        .filter { it.isNotEmpty() }

/**
 * The YouTube Music result that is the same recording as a source track, or null. The rule the
 * lyrics and canvas lookups use: lengths within [MATCH_DURATION_TOLERANCE_SECONDS] when both are
 * known, and [trackMatchScore] above 0 (same version, close title, a shared artist). The best score
 * wins; ties keep YouTube's own order. Never the top hit by default: a wrong song in an imported
 * playlist is worse than a missing one.
 */
internal fun pickLinkImportMatch(
    title: String,
    artists: List<String>,
    durationSeconds: Int,
    candidates: List<Track>,
): Track? =
    candidates
        .filter { candidate ->
            val candidateSeconds = candidate.durationSeconds ?: 0
            durationSeconds <= 0 || candidateSeconds <= 0 ||
                abs(candidateSeconds - durationSeconds) <= MATCH_DURATION_TOLERANCE_SECONDS
        }.map { candidate ->
            candidate to trackMatchScore(title, artists, candidate.title, candidate.artists.orEmpty().map { it.name })
        }.filter { (_, score) -> score > 0f }
        .maxByOrNull { (_, score) -> score }
        ?.first
