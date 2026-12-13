package com.maxrave.domain.repository

import com.maxrave.domain.data.entities.LyricsEntity
import com.maxrave.domain.data.entities.TranslatedLyricsEntity
import com.maxrave.domain.data.model.browse.album.Track
import com.maxrave.domain.data.model.browse.artist.ArtistEditorial
import com.maxrave.domain.data.model.canvas.CanvasResult
import com.maxrave.domain.data.model.lyrics.LyricsSource
import com.maxrave.domain.data.model.lyrics.LyricsSourceAnswer
import com.maxrave.domain.data.model.metadata.Lyrics
import com.maxrave.domain.manager.DataStoreManager
import com.maxrave.domain.utils.Resource
import kotlinx.coroutines.flow.Flow

interface LyricsCanvasRepository {
    fun getSavedLyrics(videoId: String): Flow<LyricsEntity?>

    /** Saves the lyrics of a song. A copy the user picked is replaced only by another pick. */
    suspend fun insertLyrics(lyricsEntity: LyricsEntity)

    /** Saves the copy the user picked, and drops the saved translation, which was made for other lyrics. */
    suspend fun insertPickedLyrics(lyricsEntity: LyricsEntity)

    /** Drops the copy the user picked for [videoId], with its translation, so the sources answer for it again. */
    suspend fun clearPickedLyrics(videoId: String)

    suspend fun insertTranslatedLyrics(translatedLyrics: TranslatedLyricsEntity)

    fun getSavedTranslatedLyrics(
        videoId: String,
        language: String,
    ): Flow<TranslatedLyricsEntity?>

    suspend fun removeTranslatedLyrics(
        videoId: String,
        language: String,
    )

    fun getYouTubeCaption(
        preferLang: String,
        videoId: String,
    ): Flow<Resource<Pair<Lyrics, Lyrics?>>>

    fun getCanvas(
        dataStoreManager: DataStoreManager,
        videoId: String,
        duration: Int,
    ): Flow<Resource<CanvasResult>>

    /**
     * Animated album artwork from the hidden AM catalog, returned as the same [CanvasResult] a
     * Spotify canvas produces and stored in the same columns. Needs no login.
     */
    fun getAMAnimatedArtwork(videoId: String): Flow<Resource<CanvasResult>>

    suspend fun updateCanvasUrl(
        videoId: String,
        canvasUrl: String,
    )

    suspend fun updateCanvasThumbUrl(
        videoId: String,
        canvasThumbUrl: String,
    )

    /**
     * Lyrics of the Spotify track that is the song: [title] and [artists] are scored against each search
     * result (see [com.maxrave.domain.utils.trackMatchScore]) together with [duration], and nothing found is
     * an error rather than the top hit.
     */
    fun getSpotifyLyrics(
        dataStoreManager: DataStoreManager,
        query: String,
        duration: Int?,
        title: String?,
        artists: List<String>,
    ): Flow<Resource<Lyrics>>

    fun getLrclibLyricsData(
        sartist: String,
        strack: String,
        duration: Int?,
    ): Flow<Resource<Lyrics>>

    fun getBetterLyrics(
        artist: String,
        track: String,
        duration: Int?,
    ): Flow<Resource<Lyrics>>

    /** The song's own lyrics at lrc.red, KuGou or NetEase; the other sources have functions of their own. */
    fun getLyricsFrom(
        source: LyricsSource,
        title: String,
        artist: String,
        duration: Int?,
    ): Flow<Resource<Lyrics>>

    /**
     * Copies of a song's lyrics for the user to choose from. [sources] are asked all at once and each answer
     * is emitted as it comes. Those that go by name are searched for [title] and [artist]; SimpMusic Lyrics and
     * YouTube know the song by [videoId].
     */
    fun searchLyrics(
        dataStoreManager: DataStoreManager,
        sources: List<LyricsSource>,
        videoId: String,
        title: String,
        artist: String,
        duration: Int?,
    ): Flow<LyricsSourceAnswer>

    /**
     * Fetch everything the hidden catalog holds for an artist: the name-logo image with its
     * dominant color, and the animated artist artwork.
     *
     * One call, because both ride the same response — splitting them would double a pair of
     * requests against an API that is not ours. Either half may be null on a success.
     */
    fun getArtistEditorial(artistName: String): Flow<Resource<ArtistEditorial>>

    fun getAITranslationLyrics(
        lyrics: Lyrics,
        targetLanguage: String,
    ): Flow<Resource<Lyrics>>

    fun getSimpMusicLyrics(videoId: String): Flow<Resource<Lyrics>>

    fun getSimpMusicTranslatedLyrics(
        videoId: String,
        language: String,
    ): Flow<Resource<Lyrics>>

    fun voteSimpMusicLyrics(
        lyricsId: String,
        upvote: Boolean,
    ): Flow<Resource<String>>

    fun voteSimpMusicTranslatedLyrics(
        translatedLyricsId: String,
        upvote: Boolean,
    ): Flow<Resource<String>>

    /** Deletes SimpMusic lyrics [lyricsId]; allowed only under the [contributorEmail] they were contributed with. */
    fun deleteSimpMusicLyrics(
        lyricsId: String,
        contributorEmail: String,
    ): Flow<Resource<String>>

    /** Deletes SimpMusic translation [translatedLyricsId]; the server allows it only for its [contributorEmail]. */
    fun deleteSimpMusicTranslatedLyrics(
        translatedLyricsId: String,
        contributorEmail: String,
    ): Flow<Resource<String>>

    /**
     * Removes the lyrics cached for [videoId] and their saved translation. [copies] names each copy a
     * provider served, lyrics or translation, as provider name to id; [isLyricsDeleted] then reports them so
     * they are skipped. Empty for the offline copy.
     */
    suspend fun deleteLyrics(
        videoId: String,
        copies: List<Pair<String, String>>,
    )

    suspend fun isLyricsDeleted(
        videoId: String,
        provider: String,
        lyricsId: String,
    ): Boolean

    fun insertSimpMusicLyrics(
        dataStoreManager: DataStoreManager,
        track: Track,
        duration: Int,
        lyrics: Lyrics,
    ): Flow<Resource<String>>

    fun insertSimpMusicTranslatedLyrics(
        dataStoreManager: DataStoreManager,
        track: Track,
        translatedLyrics: Lyrics,
        language: String,
    ): Flow<Resource<String>>
}