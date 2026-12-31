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

package com.maxrave.domain.repository

import com.maxrave.domain.data.entities.QueueEntity
import com.maxrave.domain.data.entities.SongEntity
import com.maxrave.domain.data.entities.SongInfoEntity
import com.maxrave.domain.data.model.browse.album.Track
import com.maxrave.domain.data.model.comments.YouTubeComment
import com.maxrave.domain.data.model.comments.YouTubeCommentsPage
import com.maxrave.domain.data.model.download.DownloadProgress
import com.maxrave.domain.data.model.genre.SongGenre
import com.maxrave.domain.data.model.streams.YouTubeWatchEndpoint
import com.maxrave.domain.utils.Resource
import com.maxrave.domain.utils.YouTubeLikeStatus
import kotlinx.coroutines.flow.Flow
import kotlinx.datetime.LocalDateTime
import com.maxrave.domain.data.entities.PendingDownloadEntity

interface SongRepository {
    fun getAllSongs(limit: Int): Flow<List<SongEntity>>

    suspend fun setInLibrary(
        videoId: String,
        inLibrary: LocalDateTime,
    )

    fun getSongsByListVideoId(listVideoId: List<String>): Flow<List<SongEntity>>

    fun getDownloadedSongs(): Flow<List<SongEntity>?>

    fun getDownloadingSongs(): Flow<List<SongEntity>?>

    fun getPreparingSongs(): Flow<List<SongEntity>>

    fun getDownloadedVideoIdListFromListVideoIdAsFlow(listVideoId: List<String>): Flow<List<String>>

    fun getLikedSongs(): Flow<List<SongEntity>>

    /** Liked songs crediting [channelId] anywhere in their artist list; re-emits on every change. */
    fun getLikedSongsByArtist(channelId: String): Flow<List<SongEntity>>

    /**
     * Queue every liked song that is not already offline, and return how many were queued.
     *
     * Used when the user switches auto-download on: liking a song from then on downloads it, and
     * this catches up on everything they liked before. Songs already downloaded are skipped, so
     * turning the setting off and on again costs nothing.
     */
    suspend fun downloadAllLikedSongs(): Int

    /**
     * One Smart downloads pass. Keeps the [count] songs scored highest from the last 30 days of
     * local tracking downloaded, marking each with [SongEntity.SMART_DOWNLOAD], and removes the
     * oldest marked songs once more than [count] are kept. Songs the user downloaded themselves carry
     * no mark and are never touched.
     *
     * @return how many songs were newly queued for download.
     */
    suspend fun runSmartDownloads(count: Int): Int

    /** The [count] songs Smart downloads would score highest, whatever this device has downloaded. For the watch. */
    suspend fun getMostPlayedLately(count: Int): List<String>

    /** Downloads paused by Pause all or failed, waiting for Resume or Retry, oldest first. */
    fun getPendingDownloads(): Flow<List<PendingDownloadEntity>>

    suspend fun getPendingDownloads(reason: Int): List<PendingDownloadEntity>

    /** The songs whose download failed, oldest first. */
    fun getFailedDownloads(): Flow<List<Track>>

    /** Records [videoId] as paused or failed ([PendingDownloadEntity.PAUSED], [PendingDownloadEntity.FAILED]). */
    suspend fun setPendingDownload(
        videoId: String,
        reason: Int,
        title: String? = null,
        thumbnail: String? = null,
    )

    suspend fun clearPendingDownload(videoId: String)

    /** Clears the rows of [reason], or every row when it is null. */
    suspend fun clearPendingDownloads(reason: Int? = null)

    /** Smart downloads switched off: removes every marked song, except the ones the user now keeps. */
    suspend fun clearSmartDownloads()

    /**
     * Erase the local listening history and drop every song row nothing refers to any more.
     *
     * A song is kept when its id appears anywhere else at all: in an album, a YouTube playlist, a
     * local playlist, the saved queue, a podcast, or `set_video_id`. Everything left is a row the
     * app accumulated just by seeing the track once, and it takes its lyrics, translations, cached
     * format and extra info with it.
     *
     * @return how many songs were removed.
     */
    suspend fun clearHistoryAndOrphanedSongs(): Int

    fun getCanvasSong(max: Int): Flow<List<SongEntity>>

    fun getSongById(id: String): Flow<SongEntity?>

    fun getSongAsFlow(id: String): Flow<SongEntity?>

    /**
     * Looks the song's genres up when a track starts, from the player handlers. Does nothing when
     * [stored] is not null, local tracking is off, Downloaded music only is on, or the song is
     * already being looked up. A failed request writes nothing, so the next start asks again.
     */
    fun requestGenres(
        videoId: String,
        stored: List<SongGenre>?,
    )

    /** The genres stored on the song's row as they change; null while never looked up. */
    fun getSongGenres(videoId: String): Flow<List<SongGenre>?>

    /**
     * Looks the song's genres up now when its row has none (the Info sheet asks even with local
     * tracking off). False when the request failed or Downloaded music only is on.
     */
    suspend fun lookUpGenres(videoId: String): Boolean

    /** The `RDAT…` radio id of one genre, built the way the Radio builder builds it. */
    fun genreRadioId(genre: SongGenre): String?

    /**
     * Shares the song's loudness, length, BPM, key and genres with the SimpMusic Lyrics server, from
     * the player handlers once the song has been listened to. Does nothing unless "Help build lyrics
     * database" is on, or in Downloaded music only; returns at once.
     */
    fun contributeAudioAnalysis(videoId: String)

    fun insertSong(songEntity: SongEntity): Flow<Long>

    fun updateThumbnailsSongEntity(
        thumbnail: String,
        videoId: String,
    ): Flow<Int>

    /**
     * Corrects `song.videoType` for a row that predates, or was written before, the parsers started
     * carrying YouTube's real `MUSIC_VIDEO_TYPE_*`. Callers must pass a value they actually know —
     * writing an unknown over a correct one loses information.
     */
    fun updateVideoTypeSongEntity(
        videoType: String,
        videoId: String,
    ): Flow<Int>

    suspend fun updateListenCount(videoId: String)

    suspend fun resetTotalPlayTime(videoId: String)

    suspend fun updateLikeStatus(
        videoId: String,
        likeStatus: Int,
    )

    fun updateSongInLibrary(
        inLibrary: LocalDateTime,
        videoId: String,
    ): Flow<Int>

    suspend fun updateDurationSeconds(
        durationSeconds: Int,
        videoId: String,
    )

    fun getMostPlayedSongs(): Flow<List<SongEntity>>

    suspend fun updateDownloadState(
        videoId: String,
        downloadState: Int,
    )

    suspend fun insertSongInfo(songInfo: SongInfoEntity)

    suspend fun getSongInfoEntity(videoId: String): Flow<SongInfoEntity?>

    suspend fun recoverQueue(temp: List<Track>)

    suspend fun removeQueue()

    suspend fun getSavedQueue(): Flow<List<QueueEntity>?>

    fun getContinueTrack(
        playlistId: String,
        continuation: String,
        fromPlaylist: Boolean = false,
    ): Flow<Pair<ArrayList<Track>?, String?>>

    fun getSongInfo(videoId: String): Flow<SongInfoEntity?>

    suspend fun getLikeStatus(videoId: String): Flow<YouTubeLikeStatus>

    suspend fun addToYouTubeLiked(mediaId: String?): Flow<Int>

    suspend fun addToYouTubeDisliked(mediaId: String?): Flow<Int>

    suspend fun removeFromYouTubeLiked(mediaId: String?): Flow<Int>

    fun downloadToFile(
        track: Track,
        path: String,
        videoId: String,
        isVideo: Boolean,
    ): Flow<DownloadProgress>

    fun getRelatedData(videoId: String): Flow<Resource<Pair<List<Track>, String?>>>

    /**
     * A track's comments, from YouTube Music's Comments tab: the first page and its header.
     * Success with null when the track has none (comments turned off, or a live stream with only its chat).
     */
    fun getComments(videoId: String): Flow<Resource<YouTubeCommentsPage?>>

    /** Whatever a comments token loads: the next page, a thread's replies, or more of them. */
    fun getCommentsPage(token: String): Flow<Resource<YouTubeCommentsPage>>

    /** Success with null when YouTube's answer did not carry the new comment back. */
    fun postComment(
        createCommentParams: String,
        text: String,
    ): Flow<Resource<YouTubeComment?>>

    /** Success with null when YouTube's answer did not carry the new reply back. */
    fun postCommentReply(
        createReplyParams: String,
        text: String,
    ): Flow<Resource<YouTubeComment?>>

    /** Like, dislike, or undo either: [action] is the token the comment carries for it. */
    fun performCommentAction(action: String): Flow<Resource<Unit>>

    fun getRadioFromEndpoint(endpoint: YouTubeWatchEndpoint): Flow<Resource<Pair<List<Track>, String?>>>
}