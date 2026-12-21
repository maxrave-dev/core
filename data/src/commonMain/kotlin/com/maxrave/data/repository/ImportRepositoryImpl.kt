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

package com.maxrave.data.repository

import com.maxrave.data.db.datasource.LocalDataSource
import com.maxrave.data.parser.search.parseSearchSong
import com.maxrave.data.parser.search.parseSearchVideo
import com.maxrave.domain.data.entities.LocalPlaylistEntity
import com.maxrave.domain.data.entities.SongEntity
import com.maxrave.domain.data.model.browse.album.Track
import com.maxrave.domain.data.model.importdata.ImportData
import com.maxrave.domain.data.model.importdata.ImportPlaylist
import com.maxrave.domain.data.model.importdata.ImportResult
import com.maxrave.domain.data.model.importdata.ImportSong
import com.maxrave.domain.data.model.importdata.LinkImportData
import com.maxrave.domain.data.model.importdata.LinkImportSong
import com.maxrave.domain.repository.ImportProgress
import com.maxrave.domain.repository.ImportRepository
import com.maxrave.domain.utils.MusicVideoType
import com.maxrave.domain.utils.toSongEntity
import com.maxrave.domain.utils.toTrack
import com.maxrave.domain.utils.trackMatchScore
import com.maxrave.kotlinytmusicscraper.YouTube
import com.maxrave.logger.Logger
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.FlowCollector
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlin.math.abs

private const val TAG = "ImportRepositoryImpl"

/**
 * How many songs go into one transaction.
 *
 * No DAO method takes a list and there is no ambient transaction, so writing 10,000 songs one at a
 * time means 10,000 commits. Batching is the whole performance story here.
 */
private const val SONG_BATCH_SIZE = 500

/**
 * How many tracks of a link file are searched on YouTube Music at once. Kept low because a 10,000
 * track file means 10,000+ searches from one connection, and YouTube throttles bursts.
 */
private const val MATCH_PARALLELISM = 4

/** How far apart, in seconds, a source track and a YouTube Music result may run and still match. */
private const val MATCH_DURATION_TOLERANCE_SECONDS = 3

internal class ImportRepositoryImpl(
    private val localDataSource: LocalDataSource,
    private val youTube: YouTube,
) : ImportRepository {
    /**
     * Same posture as the Room converters: unknown keys are dropped rather than rejected, so a file
     * written by a newer converter still imports.
     */
    private val jsonFormat =
        Json {
            ignoreUnknownKeys = true
        }

    override fun import(
        json: String,
        invalidFileMessage: String,
    ): Flow<ImportProgress> =
        flow {
            emit(ImportProgress.Preparing)

            if (isLinkFile(json)) {
                importLinkFile(json, invalidFileMessage)
                return@flow
            }

            val data =
                runCatching { jsonFormat.decodeFromString<ImportData>(json) }
                    .getOrElse { throwable ->
                        Logger.e(TAG, "import: cannot parse file - ${throwable.message}")
                        emit(ImportProgress.Error(invalidFileMessage))
                        return@flow
                    }

            // A file that parses but carries nothing is almost always the wrong file: with unknown
            // keys ignored, any JSON object decodes into an empty ImportData. Reporting that as an
            // error beats reporting a successful import of zero songs.
            if (data.songs.isEmpty() && data.playlists.isEmpty()) {
                Logger.e(TAG, "import: file has no songs and no playlists")
                emit(ImportProgress.Error(invalidFileMessage))
                return@flow
            }

            write(
                songs = data.songs.map { it.toSongEntity() },
                playlists = data.playlists,
                notFound = 0,
                invalidFileMessage = invalidFileMessage,
            )
        }.flowOn(Dispatchers.IO)

    /**
     * A link file names its tracks by `key` where a converted export uses `videoId`. Its playlist is
     * checked too, for a file whose songs list came out empty. Anything that does not parse as a JSON
     * object is left to the export path, which reports it exactly as before.
     */
    private fun isLinkFile(json: String): Boolean =
        runCatching {
            val root = jsonFormat.parseToJsonElement(json).jsonObject
            val song = (root["songs"] as? JsonArray)?.firstOrNull() as? JsonObject
            val playlist = (root["playlists"] as? JsonArray)?.firstOrNull() as? JsonObject
            song?.containsKey("key") == true || playlist?.containsKey("keys") == true
        }.getOrDefault(false)

    /**
     * Finds every track of a link file on YouTube Music, then writes the ones found the same way an
     * export is written. Nothing touches the database until every track has been searched, so a
     * cancelled import leaves the library as it was.
     */
    private suspend fun FlowCollector<ImportProgress>.importLinkFile(
        json: String,
        invalidFileMessage: String,
    ) {
        val data =
            runCatching { jsonFormat.decodeFromString<LinkImportData>(json) }
                .getOrElse { throwable ->
                    Logger.e(TAG, "import: cannot parse link file - ${throwable.message}")
                    emit(ImportProgress.Error(invalidFileMessage))
                    return
                }
        val songs = data.songs.distinctBy { it.key }
        if (songs.isEmpty()) {
            Logger.e(TAG, "import: link file has no songs")
            emit(ImportProgress.Error(invalidFileMessage))
            return
        }

        val matches = HashMap<String, Track>(songs.size)
        var searched = 0
        var failed = 0
        var lastFailure: Throwable? = null
        emit(ImportProgress.Matching(processed = 0, total = songs.size))
        // Each group is searched in parallel and progress is emitted between groups: a flow may only
        // emit from its own coroutine, so the searches cannot report progress themselves.
        songs.chunked(MATCH_PARALLELISM).forEach { group ->
            val results = coroutineScope { group.map { song -> async { song to findOnYouTubeMusic(song) } }.awaitAll() }
            results.forEach { (song, result) ->
                result
                    .onSuccess { track ->
                        if (track != null) {
                            matches[song.key] = track
                        } else {
                            Logger.d(TAG, "import: not found on YouTube Music: ${song.title}")
                        }
                    }.onFailure { throwable ->
                        failed++
                        lastFailure = throwable
                    }
            }
            searched += group.size
            emit(ImportProgress.Matching(processed = searched, total = songs.size))
        }
        Logger.i(TAG, "import: link file, ${matches.size} of ${songs.size} tracks found, $failed searches failed")

        // Every search failing means YouTube Music could not be reached, not that nothing exists
        // there; saying "N songs not found" would send the user looking in the wrong place.
        if (failed == songs.size) {
            emit(ImportProgress.Error(lastFailure?.message ?: invalidFileMessage))
            return
        }

        write(
            songs = matches.values.distinctBy { it.videoId }.map { it.toSongEntity() },
            // A playlist none of whose tracks were found would only be an empty shell.
            playlists =
                data.playlists.mapNotNull { playlist ->
                    val videoIds = playlist.keys.mapNotNull { matches[it]?.videoId }
                    if (videoIds.isEmpty()) {
                        null
                    } else {
                        ImportPlaylist(title = playlist.title, thumbnail = playlist.thumbnail, videoIds = videoIds)
                    }
                },
            notFound = songs.size - matches.size,
            invalidFileMessage = invalidFileMessage,
        )
    }

    /**
     * Searches songs first and falls back to videos, since some tracks exist on YouTube Music only as
     * an upload. Success with null means searched and not found; failure means a search did not
     * complete.
     */
    private suspend fun findOnYouTubeMusic(song: LinkImportSong): Result<Track?> {
        val query = listOfNotNull(song.title, song.artistName?.firstOrNull()).joinToString(" ")
        val artists = linkImportArtists(song.artistName)
        val songResults =
            youTube
                .search(query, YouTube.SearchFilter.FILTER_SONG)
                .mapCatching { result -> parseSearchSong(result).map { it.toTrack() } }
                .getOrElse { return Result.failure(it) }
        pickLinkImportMatch(song.title, artists, song.durationSeconds, songResults)?.let { return Result.success(it) }
        return youTube
            .search(query, YouTube.SearchFilter.FILTER_VIDEO)
            .mapCatching { result -> parseSearchVideo(result).map { it.toTrack() } }
            .map { videos -> pickLinkImportMatch(song.title, artists, song.durationSeconds, videos) }
    }

    /**
     * Writes songs in batches, then one local playlist per entry. Shared by both kinds of file: an
     * export reaches here unchanged, a link file once its tracks have been found.
     */
    private suspend fun FlowCollector<ImportProgress>.write(
        songs: List<SongEntity>,
        playlists: List<ImportPlaylist>,
        notFound: Int,
        invalidFileMessage: String,
    ) {
        runCatching {
            val songIds = songs.mapTo(HashSet()) { it.videoId }
            val total = songs.size

            var written = 0
            songs.chunked(SONG_BATCH_SIZE).forEach { chunk ->
                localDataSource.insertSongs(chunk)
                written += chunk.size
                emit(ImportProgress.Importing(processed = written, total = total))
            }

            var playlistsCreated = 0
            var skippedEntries = 0
            playlists.forEach { playlist ->
                // Dropping ids with no song row is what keeps the foreign key on
                // pair_song_local_playlist satisfied; positions are then taken from the index
                // in the filtered list so they stay contiguous from 0.
                val videoIds = playlist.videoIds.filter { it in songIds }
                skippedEntries += playlist.videoIds.size - videoIds.size
                val playlistId =
                    localDataSource.insertLocalPlaylistWithTracks(
                        localPlaylist = playlist.toLocalPlaylistEntity(videoIds),
                        videoIds = videoIds,
                    )
                if (playlistId != -1L) playlistsCreated++
            }

            ImportResult(
                playlistsCreated = playlistsCreated,
                songsImported = written,
                skippedEntries = skippedEntries,
                notFound = notFound,
            )
        }.onSuccess { result ->
            Logger.i(TAG, "import: $result")
            emit(ImportProgress.Success(result))
        }.onFailure { throwable ->
            Logger.e(TAG, "import: failed while writing - ${throwable.message}")
            emit(ImportProgress.Error(throwable.message ?: invalidFileMessage))
        }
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

/**
 * Mirrors `Track.toSongEntity()`, filling the runtime-only columns with the values an imported
 * track starts life with: not liked, never played, not downloaded, available.
 *
 * [ImportSong.artistId] is kept only when it lines up one-to-one with [ImportSong.artistName].
 * `SongEntity.toTrack()` walks the name list and indexes into the id list, so a non-null id list
 * that is shorter would be read past its end.
 *
 * [ImportSong.videoType] arrives from a file this app did not write, so it is normalized rather
 * than trusted: a real `MUSIC_VIDEO_TYPE_*` is kept, anything else becomes the empty "unknown"
 * the column already uses, and the playback path fills it in from the API on first play.
 */
private fun ImportSong.toSongEntity(): SongEntity =
    SongEntity(
        videoId = videoId,
        albumId = albumId,
        albumName = albumName,
        artistId = artistId?.takeIf { it.size == (artistName?.size ?: 0) },
        artistName = artistName,
        duration = duration,
        durationSeconds = durationSeconds,
        isAvailable = true,
        isExplicit = isExplicit,
        likeStatus = "",
        thumbnails = thumbnails,
        title = title,
        videoType = MusicVideoType.normalize(videoType) ?: "",
        category = null,
        resultType = null,
        liked = false,
        totalPlayTime = 0,
        downloadState = 0,
    )

/**
 * Imported playlists are local-only: no YouTube id, no sync state, nothing to download yet.
 *
 * [videoIds] is the already-filtered track list, written to the `tracks` column once rather than
 * updated per track.
 */
private fun ImportPlaylist.toLocalPlaylistEntity(videoIds: List<String>): LocalPlaylistEntity =
    LocalPlaylistEntity(
        title = title,
        thumbnail = thumbnail,
        tracks = videoIds,
    )
