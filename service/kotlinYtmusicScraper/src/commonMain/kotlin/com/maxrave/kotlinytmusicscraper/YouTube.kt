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

package com.maxrave.kotlinytmusicscraper

import com.eygraber.uri.toKmpUri
import com.maxrave.common.ITAG
import com.maxrave.domain.data.model.radiobuilder.RadioBuilder
import com.maxrave.domain.data.model.radiobuilder.RadioSeed
import com.maxrave.kotlinytmusicscraper.YouTube.Companion.DEFAULT_VISITOR_DATA
import com.maxrave.kotlinytmusicscraper.extension.toListFormat
import com.maxrave.kotlinytmusicscraper.extractor.ExtractSource
import com.maxrave.kotlinytmusicscraper.extractor.VideoUnavailableException
import com.maxrave.kotlinytmusicscraper.extractor.audioTrackRank
import com.maxrave.kotlinytmusicscraper.extractor.contentLengthOf
import com.maxrave.kotlinytmusicscraper.extractor.namesVideoAsGone
import com.maxrave.kotlinytmusicscraper.extractor.orderByAudioTrack
import com.maxrave.kotlinytmusicscraper.models.AccountInfo
import com.maxrave.kotlinytmusicscraper.models.AlbumItem
import com.maxrave.kotlinytmusicscraper.models.Artist
import com.maxrave.kotlinytmusicscraper.models.ArtistItem
import com.maxrave.kotlinytmusicscraper.models.BrowseEndpoint
import com.maxrave.kotlinytmusicscraper.models.GridRenderer
import com.maxrave.kotlinytmusicscraper.models.MediaType
import com.maxrave.kotlinytmusicscraper.models.MusicCarouselShelfRenderer
import com.maxrave.kotlinytmusicscraper.models.MusicResponsiveListItemRenderer
import com.maxrave.kotlinytmusicscraper.models.MusicShelfRenderer
import com.maxrave.kotlinytmusicscraper.models.MusicTwoRowItemRenderer
import com.maxrave.kotlinytmusicscraper.models.PlaylistItem
import com.maxrave.kotlinytmusicscraper.models.ReturnYouTubeDislikeResponse
import com.maxrave.kotlinytmusicscraper.models.Run
import com.maxrave.kotlinytmusicscraper.models.SearchSuggestions
import com.maxrave.kotlinytmusicscraper.models.SectionListRenderer
import com.maxrave.kotlinytmusicscraper.models.SongInfo
import com.maxrave.kotlinytmusicscraper.models.SongItem
import com.maxrave.kotlinytmusicscraper.models.TidalMetadataResult
import com.maxrave.kotlinytmusicscraper.models.VideoItem
import com.maxrave.kotlinytmusicscraper.models.WatchEndpoint
import com.maxrave.kotlinytmusicscraper.models.YTItem
import com.maxrave.kotlinytmusicscraper.models.YTItemType
import com.maxrave.kotlinytmusicscraper.models.YouTubeClient
import com.maxrave.kotlinytmusicscraper.models.YouTubeClient.Companion.TVHTML5
import com.maxrave.kotlinytmusicscraper.models.YouTubeClient.Companion.WEB
import com.maxrave.kotlinytmusicscraper.models.YouTubeClient.Companion.WEB_REMIX
import com.maxrave.kotlinytmusicscraper.models.YouTubeLocale
import com.maxrave.kotlinytmusicscraper.models.getContinuation
import com.maxrave.kotlinytmusicscraper.models.oddElements
import com.maxrave.kotlinytmusicscraper.models.response.AccountMenuResponse
import com.maxrave.kotlinytmusicscraper.models.response.AccountSwitcherEndpointResponse
import com.maxrave.kotlinytmusicscraper.models.response.AddItemYouTubePlaylistResponse
import com.maxrave.kotlinytmusicscraper.models.response.BrowseResponse
import com.maxrave.kotlinytmusicscraper.models.response.CommentsResponse
import com.maxrave.kotlinytmusicscraper.models.response.CreatePlaylistResponse
import com.maxrave.kotlinytmusicscraper.models.response.ImageUploadResponse
import com.maxrave.kotlinytmusicscraper.models.response.DownloadProgress
import com.maxrave.kotlinytmusicscraper.models.response.GetQueueResponse
import com.maxrave.kotlinytmusicscraper.models.response.GetSearchSuggestionsResponse
import com.maxrave.kotlinytmusicscraper.models.response.LikeStatus
import com.maxrave.kotlinytmusicscraper.models.response.NextAndroidMusicResponse
import com.maxrave.kotlinytmusicscraper.models.response.NextResponse
import com.maxrave.kotlinytmusicscraper.models.response.PipedResponse
import com.maxrave.kotlinytmusicscraper.models.response.PlayerResponse
import com.maxrave.kotlinytmusicscraper.models.response.SearchResponse
import com.maxrave.kotlinytmusicscraper.models.response.SimpMusicChartResponse
import com.maxrave.kotlinytmusicscraper.models.response.TidalSearchResponse
import com.maxrave.kotlinytmusicscraper.models.response.TidalOAuthResponse
import com.maxrave.kotlinytmusicscraper.models.response.RemoteConfig
import com.maxrave.kotlinytmusicscraper.models.response.ResolveUrlResponse
import com.maxrave.kotlinytmusicscraper.models.response.toLikeStatus
import com.maxrave.kotlinytmusicscraper.models.response.toListAccountInfo
import com.maxrave.kotlinytmusicscraper.models.simpmusic.FdroidResponse
import com.maxrave.kotlinytmusicscraper.models.simpmusic.GithubResponse
import com.maxrave.kotlinytmusicscraper.models.sponsorblock.SkipSegments
import com.maxrave.kotlinytmusicscraper.models.youtube.GhostResponse
import com.maxrave.kotlinytmusicscraper.models.youtube.Transcript
import com.maxrave.kotlinytmusicscraper.models.youtube.YouTubeInitialPage
import com.maxrave.kotlinytmusicscraper.models.youtube.tryDecodeText
import com.maxrave.kotlinytmusicscraper.pages.AlbumPage
import com.maxrave.kotlinytmusicscraper.pages.ArtistPage
import com.maxrave.kotlinytmusicscraper.pages.ArtistSection
import com.maxrave.kotlinytmusicscraper.pages.BrowseResult
import com.maxrave.kotlinytmusicscraper.pages.CommentItem
import com.maxrave.kotlinytmusicscraper.pages.CommentsPage
import com.maxrave.kotlinytmusicscraper.pages.CommentsPageParser
import com.maxrave.kotlinytmusicscraper.pages.ExplorePage
import com.maxrave.kotlinytmusicscraper.pages.MoodAndGenres
import com.maxrave.kotlinytmusicscraper.pages.NextPage
import com.maxrave.kotlinytmusicscraper.pages.NextResult
import com.maxrave.kotlinytmusicscraper.pages.PlaylistContinuationPage
import com.maxrave.kotlinytmusicscraper.pages.PlaylistPage
import com.maxrave.kotlinytmusicscraper.pages.RadioBuilderParser
import com.maxrave.kotlinytmusicscraper.pages.RelatedPage
import com.maxrave.kotlinytmusicscraper.pages.SearchPage
import com.maxrave.kotlinytmusicscraper.pages.SearchResult
import com.maxrave.kotlinytmusicscraper.pages.SearchSuggestionPage
import com.maxrave.kotlinytmusicscraper.parser.fromPlaylistContinuationToTrackWithSetVideoId
import com.maxrave.kotlinytmusicscraper.parser.fromPlaylistContinuationToTracks
import com.maxrave.kotlinytmusicscraper.parser.fromPlaylistToTrack
import com.maxrave.kotlinytmusicscraper.parser.fromPlaylistToTrackWithSetVideoId
import com.maxrave.kotlinytmusicscraper.parser.getContinuePlaylistContinuation
import com.maxrave.kotlinytmusicscraper.parser.getPlaylistContinuation
import com.maxrave.kotlinytmusicscraper.parser.getReloadParams
import com.maxrave.kotlinytmusicscraper.parser.getSuggestionSongItems
import com.maxrave.kotlinytmusicscraper.parser.hasReloadParams
import com.maxrave.logger.Logger
import com.mohamedrejeb.ksoup.html.parser.KsoupHtmlHandler
import com.mohamedrejeb.ksoup.html.parser.KsoupHtmlParser
import io.ktor.client.call.body
import io.ktor.client.engine.ProxyBuilder
import io.ktor.client.engine.http
import io.ktor.client.statement.bodyAsText
import io.ktor.http.URLBuilder
import io.ktor.http.parseQueryString
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.datetime.TimeZone
import kotlinx.datetime.daysUntil
import kotlinx.datetime.toLocalDateTime
import kotlinx.datetime.todayIn
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.jvm.JvmInline
import kotlin.math.abs
import kotlin.math.round
import kotlin.random.Random
import kotlin.time.Clock
import kotlin.time.ExperimentalTime
import kotlin.time.Instant

private const val TAG = "YouTubeScraper"

// The tag Android's Extractor logs under, so a tier reads the same on every platform.
private const val EXTRACTOR_TAG = "Extractor"

/**
 * Special thanks to [z-huang/InnerTune](https://github.com/z-huang/InnerTune)
 * This library is from [z-huang/InnerTune] and I just modified it to comply with SimpMusic
 *
 * Here is the object that can create all request to YouTube Music and Spotify in SimpMusic
 * Using YouTube Internal API
 * @author maxrave-dev
 */

class YouTube {
    private val ytMusic = Ytmusic()

    private val tidalTokenMutex = Mutex()
    private var tidalAccessToken: String? = null
    private var tidalTokenExpiresAt: Long = 0L

    /**
     * Set the locale and language for YouTube Music
     */
    var locale: YouTubeLocale
        get() = ytMusic.locale
        set(value) {
            ytMusic.locale = value
        }

    /**
     * Set custom visitorData for client (default is @see [DEFAULT_VISITOR_DATA])
     */
    var visitorData: String?
        get() = ytMusic.visitorData
        set(value) {
            ytMusic.visitorData = value
        }

    var dataSyncId: String?
        get() = ytMusic.dataSyncId
        set(value) {
            ytMusic.dataSyncId = value
        }

    /**
     * Set cookie and authentication header for client (for log in option)
     */
    var cookie: String?
        get() = ytMusic.cookie
        set(value) {
            ytMusic.cookie = value
        }

    /** See [Ytmusic.signInRefused]. */
    val signInRefused: Flow<Boolean>
        get() = ytMusic.signInRefused

    var pageId: String?
        get() = ytMusic.pageId
        set(value) {
            ytMusic.pageId = value
        }

    var authUser: Int
        get() = ytMusic.authUser
        set(value) {
            ytMusic.authUser = value
        }

    /**
     * TIDAL credentials, backed by [Ytmusic]. Set by the data layer from cached remote config.
     */
    var tidalClientId: String
        get() = ytMusic.tidalClientId
        set(value) {
            ytMusic.tidalClientId = value
        }

    var tidalClientSecret: String
        get() = ytMusic.tidalClientSecret
        set(value) {
            ytMusic.tidalClientSecret = value
        }

    /**
     * Json deserializer for PO token request
     */
    private val poTokenJsonDeserializer =
        Json {
            ignoreUnknownKeys = true
            encodeDefaults = true
            coerceInputValues = true
            useArrayPolymorphism = true
        }

    private fun String.getPoToken(): String? =
        this
            .replace("[", "")
            .replace("]", "")
            .split(",")
            .findLast { it.contains("\"") }
            ?.replace("\"", "")

    /**
     * Remove proxy for client
     */
    fun removeProxy() {
        ytMusic.proxy = null
    }

    /**
     * Set the proxy for client
     */
    fun setProxy(
        isHttp: Boolean,
        host: String,
        port: Int,
    ) {
        runCatching {
            if (isHttp) ProxyBuilder.http("$host:$port") else ProxyBuilder.socks(host, port)
        }.onSuccess {
            ytMusic.proxy = it
        }.onFailure {
            it.printStackTrace()
        }
    }

    private val listPipedInstances =
        listOf(
            "https://pipedapi.nosebs.ru",
            "https://pipedapi.kavin.rocks",
            "https://pipedapi.tokhmi.xyz",
            "https://pipedapi.syncpundit.io",
            "https://pipedapi.leptons.xyz",
            "https://pipedapi.r4fo.com",
            "https://yapi.vyper.me",
            "https://pipedapi-libre.kavin.rocks",
        )

    /**
     * Search for a song, album, artist, playlist, etc.
     * @param query the search query
     * @param filter the search filter (see in [SearchFilter])
     * @return a [Result]<[SearchResult]> object
     */
    suspend fun search(
        query: String,
        filter: SearchFilter,
    ): Result<SearchResult> =
        runCatching {
            val response = ytMusic.search(WEB_REMIX, query, filter.value).body<SearchResponse>()
            SearchResult(
                items =
                    response.contents
                        ?.tabbedSearchResultsRenderer
                        ?.tabs
                        ?.firstOrNull()
                        ?.tabRenderer
                        ?.content
                        ?.sectionListRenderer
                        ?.contents
                        ?.lastOrNull()
                        ?.musicShelfRenderer
                        ?.contents
                        ?.mapNotNull {
                            SearchPage.toYTItem(it.musicResponsiveListItemRenderer)
                        }.orEmpty(),
                listPodcast =
                    response.contents
                        ?.tabbedSearchResultsRenderer
                        ?.tabs
                        ?.firstOrNull()
                        ?.tabRenderer
                        ?.content
                        ?.sectionListRenderer
                        ?.contents
                        ?.lastOrNull()
                        ?.musicShelfRenderer
                        ?.contents
                        ?.mapNotNull {
                            SearchPage.toPodcast(it.musicResponsiveListItemRenderer)
                        }.orEmpty(),
                continuation =
                    response.contents
                        ?.tabbedSearchResultsRenderer
                        ?.tabs
                        ?.firstOrNull()
                        ?.tabRenderer
                        ?.content
                        ?.sectionListRenderer
                        ?.contents
                        ?.lastOrNull()
                        ?.musicShelfRenderer
                        ?.continuations
                        ?.getContinuation(),
            )
        }

    /**
     * Every search request response a limited data. Use this function to get the next data
     * @param continuation continuation token from [SearchResult.continuation]
     * @return a [Result]<[SearchResult]> object
     */
    suspend fun searchContinuation(continuation: String): Result<SearchResult> =
        runCatching {
            val response = ytMusic.search(WEB_REMIX, continuation = continuation).body<SearchResponse>()
            SearchResult(
                items =
                    response.continuationContents
                        ?.musicShelfContinuation
                        ?.contents
                        ?.mapNotNull {
                            SearchPage.toYTItem(it.musicResponsiveListItemRenderer)
                        }!!,
                listPodcast =
                    response.continuationContents.musicShelfContinuation.contents
                        .mapNotNull {
                            SearchPage.toPodcast(it.musicResponsiveListItemRenderer)
                        }.orEmpty(),
                continuation =
                    response.continuationContents.musicShelfContinuation.continuations
                        ?.getContinuation(),
            )
        }

    /**
     * Get the album page data from YouTube Music
     * @param browseId the album browseId
     * @param withSongs if true, the function will get the songs data too
     * @return a [Result]<[AlbumPage]> object
     */
    suspend fun album(
        browseId: String,
        withSongs: Boolean = true,
    ): Result<AlbumPage> =
        runCatching {
            val response = ytMusic.browse(WEB_REMIX, browseId).body<BrowseResponse>()
            val playlistId =
                response.microformat
                    ?.microformatDataRenderer
                    ?.urlCanonical
                    ?.substringAfterLast('=')!!
            val albumItem =
                AlbumItem(
                    browseId = browseId,
                    playlistId = playlistId,
                    title =
                        response.contents
                            ?.twoColumnBrowseResultsRenderer
                            ?.tabs
                            ?.firstOrNull()
                            ?.tabRenderer
                            ?.content
                            ?.sectionListRenderer
                            ?.contents
                            ?.firstOrNull()
                            ?.musicResponsiveHeaderRenderer
                            ?.title
                            ?.runs
                            ?.firstOrNull()
                            ?.text ?: "",
                    artists =
                        response.contents
                            ?.twoColumnBrowseResultsRenderer
                            ?.tabs
                            ?.firstOrNull()
                            ?.tabRenderer
                            ?.content
                            ?.sectionListRenderer
                            ?.contents
                            ?.firstOrNull()
                            ?.musicResponsiveHeaderRenderer
                            ?.straplineTextOne
                            ?.runs
                            ?.oddElements()
                            ?.map {
                                Artist(
                                    name = it.text,
                                    id = it.navigationEndpoint?.browseEndpoint?.browseId,
                                )
                            }!!,
                    year =
                        response.contents.twoColumnBrowseResultsRenderer.tabs
                            .firstOrNull()
                            ?.tabRenderer
                            ?.content
                            ?.sectionListRenderer
                            ?.contents
                            ?.firstOrNull()
                            ?.musicResponsiveHeaderRenderer
                            ?.subtitle
                            ?.runs
                            ?.lastOrNull()
                            ?.text
                            ?.toIntOrNull(),
                    thumbnail =
                        response.contents.twoColumnBrowseResultsRenderer.tabs
                            .firstOrNull()
                            ?.tabRenderer
                            ?.content
                            ?.sectionListRenderer
                            ?.contents
                            ?.firstOrNull()
                            ?.musicResponsiveHeaderRenderer
                            ?.thumbnail
                            ?.musicThumbnailRenderer
                            ?.getThumbnailUrl()!!,
                )
            AlbumPage(
                album = albumItem,
                songs =
                    if (withSongs) {
                        albumSongs(
                            response.contents
                                .twoColumnBrowseResultsRenderer
                                .secondaryContents
                                ?.sectionListRenderer
                                ?.contents
                                ?.firstOrNull()
                                ?.musicShelfRenderer
                                ?.contents,
                            albumItem,
                        ).getOrThrow()
                    } else {
                        emptyList()
                    },
                description =
                    getDescription(
                        response.contents.twoColumnBrowseResultsRenderer.tabs
                            .firstOrNull()
                            ?.tabRenderer
                            ?.content
                            ?.sectionListRenderer
                            ?.contents
                            ?.firstOrNull()
                            ?.musicResponsiveHeaderRenderer
                            ?.description
                            ?.musicDescriptionShelfRenderer
                            ?.description
                            ?.runs,
                    ),
                duration =
                    response.contents.twoColumnBrowseResultsRenderer.tabs
                        .firstOrNull()
                        ?.tabRenderer
                        ?.content
                        ?.sectionListRenderer
                        ?.contents
                        ?.firstOrNull()
                        ?.musicResponsiveHeaderRenderer
                        ?.secondSubtitle
                        ?.runs
                        ?.get(2)
                        ?.text ?: "",
                thumbnails =
                    response.contents.twoColumnBrowseResultsRenderer.tabs
                        .firstOrNull()
                        ?.tabRenderer
                        ?.content
                        ?.sectionListRenderer
                        ?.contents
                        ?.firstOrNull()
                        ?.musicResponsiveHeaderRenderer
                        ?.thumbnail
                        ?.musicThumbnailRenderer
                        ?.thumbnail,
                otherVersion =
                    response.contents
                        .twoColumnBrowseResultsRenderer
                        .secondaryContents
                        ?.sectionListRenderer
                        ?.contents
                        ?.lastOrNull()
                        ?.musicCarouselShelfRenderer
                        ?.contents
                        ?.mapNotNull {
                            AlbumPage.fromMusicTwoRowItemRenderer(
                                it.musicTwoRowItemRenderer,
                            )
                        } ?: emptyList(),
            )
        }

    /**
     * Joins every run of a description. A link run contributes its `urlEndpoint` URL rather than
     * its text, which YouTube shortens for display (`…/wiki/Ariana_...`) — the description view
     * makes URLs clickable, and the shortened form would open the wrong page.
     */
    private fun getDescription(runs: List<Run>?): String {
        var description = ""
        if (!runs.isNullOrEmpty()) {
            for (run in runs) {
                description += run.navigationEndpoint?.urlEndpoint?.url ?: run.text
            }
        }
        Logger.d("description", description)
        return description
    }

    private fun albumSongs(
        content: List<MusicShelfRenderer.Content>?,
        album: AlbumItem,
    ): Result<List<SongItem>> =
        runCatching {
            if (content == null) {
                return@runCatching emptyList()
            } else {
                return@runCatching content.mapNotNull {
                    AlbumPage.fromMusicResponsiveListItemRenderer(it.musicResponsiveListItemRenderer, album)
                }
            }
        }

    suspend fun testArtist(browseId: String): Result<ArrayList<ArtistSection>> =
        runCatching {
            val response = ytMusic.browse(WEB_REMIX, browseId).body<BrowseResponse>()
            val artistSections = arrayListOf<ArtistSection>()
            val content =
                response.contents
                    ?.singleColumnBrowseResultsRenderer
                    ?.tabs
                    ?.firstOrNull()
                    ?.tabRenderer
                    ?.content
                    ?.sectionListRenderer
                    ?.contents
            if (content != null) {
                for (i in 0 until content.size) {
                    ArtistPage
                        .fromSectionListRendererContent(content.get(i))
                        ?.let { artistSections.add(it) }
                    Logger.d(TAG, "Section $i checking \n artistSection ${artistSections.lastOrNull()}")
                }
            }
            return@runCatching artistSections
        }

    /**
     * Get the artist page data from YouTube Music
     * @param browseId the artist browseId
     * @return a [Result]<[ArtistPage]> object
     */
    suspend fun artist(browseId: String): Result<ArtistPage> =
        runCatching {
            val response = ytMusic.browse(WEB_REMIX, browseId).body<BrowseResponse>()
            ArtistPage(
                artist =
                    ArtistItem(
                        id = browseId,
                        title =
                            response.header
                                ?.musicImmersiveHeaderRenderer
                                ?.title
                                ?.runs
                                ?.firstOrNull()
                                ?.text
                                ?: response.header
                                    ?.musicVisualHeaderRenderer
                                    ?.title
                                    ?.runs
                                    ?.firstOrNull()
                                    ?.text!!,
                        thumbnail =
                            response.header
                                ?.musicImmersiveHeaderRenderer
                                ?.thumbnail
                                ?.musicThumbnailRenderer
                                ?.getThumbnailUrl()
                                ?: response.header
                                    ?.musicVisualHeaderRenderer
                                    ?.foregroundThumbnail
                                    ?.musicThumbnailRenderer
                                    ?.getThumbnailUrl()!!,
                        shuffleEndpoint =
                            response.header
                                ?.musicImmersiveHeaderRenderer
                                ?.playButton
                                ?.buttonRenderer
                                ?.navigationEndpoint
                                ?.watchEndpoint,
                        radioEndpoint =
                            response.header
                                ?.musicImmersiveHeaderRenderer
                                ?.startRadioButton
                                ?.buttonRenderer
                                ?.navigationEndpoint
                                ?.watchEndpoint,
                    ),
                sections =
                    response.contents
                        ?.singleColumnBrowseResultsRenderer
                        ?.tabs
                        ?.firstOrNull()
                        ?.tabRenderer
                        ?.content
                        ?.sectionListRenderer
                        ?.contents
                        ?.mapNotNull(ArtistPage::fromSectionListRendererContent)!!,
                // Every run, not just the first: YouTube splits the text at each link, so the first
                // run alone stops at "From Wikipedia (".
                description =
                    response.header
                        ?.musicImmersiveHeaderRenderer
                        ?.description
                        ?.runs
                        ?.let(::getDescription),
                subscribers =
                    response.header
                        ?.musicImmersiveHeaderRenderer
                        ?.subscriptionButton
                        ?.subscribeButtonRenderer
                        ?.longSubscriberCountText
                        ?.runs
                        ?.get(
                            0,
                        )?.text,
                view =
                    response.contents.singleColumnBrowseResultsRenderer.tabs[0]
                        .tabRenderer.content
                        ?.sectionListRenderer
                        ?.contents
                        ?.lastOrNull()
                        ?.musicDescriptionShelfRenderer
                        ?.subheader
                        ?.runs
                        ?.firstOrNull()
                        ?.text,
            )
        }

    suspend fun getYouTubePlaylistFullTracksWithSetVideoId(playlistId: String): Result<List<Pair<SongItem, String>>> =
        runCatching {
            val plId = if (playlistId.startsWith("VL")) playlistId else "VL$playlistId"
            // SongItem / SetVideoId
            val listPair = mutableListOf<Pair<SongItem, String>>()
            val response = ytMusic.playlist(plId).body<BrowseResponse>()
            listPair.addAll(
                response.fromPlaylistToTrackWithSetVideoId(),
            )
            var continuation = response.getPlaylistContinuation()
            // A token seen twice would loop forever.
            val seenContinuations = mutableSetOf<String>()
            while (continuation != null && seenContinuations.add(continuation)) {
                // A page that fails ends the walk but keeps the pages already read, rather than
                // failing the whole result.
                val continuationResponse =
                    runCatching {
                        ytMusic
                            .browse(
                                client = WEB_REMIX,
                                setLogin = true,
                                params = null,
                                continuation = continuation,
                            ).body<BrowseResponse>()
                    }.getOrNull() ?: break
                // Continuation pages carry their rows in a different shape from the first page:
                // read with the first-page parser they yielded nothing, so every track past the
                // first page (100) was missing.
                listPair.addAll(
                    continuationResponse.fromPlaylistContinuationToTrackWithSetVideoId(),
                )
                continuation = continuationResponse.getPlaylistContinuation()
            }

            return@runCatching listPair
        }

    suspend fun getSuggestionsTrackForPlaylist(playlistId: String): Result<Pair<String?, List<SongItem>?>?> =
        runCatching {
            val initialResponse =
                ytMusic
                    .playlist(
                        if (playlistId.startsWith("VL")) playlistId else "VL$playlistId",
                    ).body<BrowseResponse>()
            var continuation = initialResponse.getPlaylistContinuation()
            Logger.d(TAG, "YouTube: getSuggestionsTrackForPlaylist: $continuation")
            while (continuation != null) {
                val continuationResponse =
                    ytMusic
                        .browse(
                            client = WEB_REMIX,
                            setLogin = true,
                            params = "wAEB",
                            continuation = continuation,
                        ).body<BrowseResponse>()
                Logger.d(TAG, "YouTube: getSuggestionsTrackForPlaylist: ${continuationResponse.getReloadParams()}")
                if (continuationResponse.hasReloadParams()) {
                    return@runCatching Pair(continuationResponse.getReloadParams(), continuationResponse.getSuggestionSongItems())
                } else {
                    continuation = continuationResponse.getContinuePlaylistContinuation()
                }
            }
            return@runCatching null
        }

    suspend fun getPlaylistFullTracks(playlistId: String): Result<List<SongItem>> =
        runCatching {
            val songs = mutableListOf<SongItem>()
            val response = ytMusic.playlist(playlistId).body<BrowseResponse>()
            songs.addAll(
                response.fromPlaylistToTrack(),
            )
            var continuation = response.getPlaylistContinuation()
            while (continuation != null) {
                val continuationResponse =
                    ytMusic
                        .browse(
                            client = WEB_REMIX,
                            setLogin = true,
                            params = null,
                            continuation = continuation,
                        ).body<BrowseResponse>()
                songs.addAll(
                    continuationResponse.fromPlaylistContinuationToTracks(),
                )
                continuation = continuationResponse.getContinuePlaylistContinuation()
            }
            return@runCatching songs
        }

    /**
     * Get the playlist page data from YouTube Music
     * @param playlistId the playlistId
     * @return a [Result]<[PlaylistPage]> object
     */
    suspend fun playlist(playlistId: String): Result<PlaylistPage> =
        runCatching {
            val response =
                ytMusic
                    .browse(
                        client = WEB_REMIX,
                        browseId = "VL$playlistId",
                        setLogin = true,
                    ).body<BrowseResponse>()
            val header =
                response.header?.musicDetailHeaderRenderer
                    ?: response.header
                        ?.musicEditablePlaylistDetailHeaderRenderer
                        ?.header
                        ?.musicDetailHeaderRenderer!!
            PlaylistPage(
                playlist =
                    PlaylistItem(
                        id = playlistId,
                        title =
                            header.title.runs
                                ?.firstOrNull()
                                ?.text!!,
                        author =
                            header.subtitle.runs?.getOrNull(2)?.let {
                                Artist(
                                    name = it.text,
                                    id = it.navigationEndpoint?.browseEndpoint?.browseId,
                                )
                            },
                        songCountText =
                            header.secondSubtitle.runs
                                ?.firstOrNull()
                                ?.text,
                        thumbnail = header.thumbnail.croppedSquareThumbnailRenderer?.getThumbnailUrl()!!,
                        playEndpoint = null,
                        shuffleEndpoint =
                            header.menu.menuRenderer.topLevelButtons
                                ?.firstOrNull()
                                ?.buttonRenderer
                                ?.navigationEndpoint
                                ?.watchPlaylistEndpoint!!,
                        radioEndpoint =
                            header.menu.menuRenderer.items
                                .find {
                                    it.menuNavigationItemRenderer?.icon?.iconType == "MIX"
                                }?.menuNavigationItemRenderer
                                ?.navigationEndpoint
                                ?.watchPlaylistEndpoint!!,
                    ),
                songs =
                    response.contents
                        ?.singleColumnBrowseResultsRenderer
                        ?.tabs
                        ?.firstOrNull()
                        ?.tabRenderer
                        ?.content
                        ?.sectionListRenderer
                        ?.contents
                        ?.firstOrNull()
                        ?.musicPlaylistShelfRenderer
                        ?.contents
                        ?.mapNotNull {
                            PlaylistPage.fromMusicResponsiveListItemRenderer(it.musicResponsiveListItemRenderer)
                        }!!,
                songsContinuation =
                    response.contents.singleColumnBrowseResultsRenderer.tabs
                        .firstOrNull()
                        ?.tabRenderer
                        ?.content
                        ?.sectionListRenderer
                        ?.contents
                        ?.firstOrNull()
                        ?.musicPlaylistShelfRenderer
                        ?.continuations
                        ?.getContinuation(),
                continuation =
                    response.contents.singleColumnBrowseResultsRenderer.tabs
                        .firstOrNull()
                        ?.tabRenderer
                        ?.content
                        ?.sectionListRenderer
                        ?.continuations
                        ?.getContinuation(),
            )
        }

    suspend fun playlistContinuation(continuation: String) =
        runCatching {
            val response =
                ytMusic
                    .browse(
                        client = WEB_REMIX,
                        continuation = continuation,
                        setLogin = true,
                    ).body<BrowseResponse>()
            PlaylistContinuationPage(
                songs =
                    response.continuationContents?.musicPlaylistShelfContinuation?.contents?.mapNotNull {
                        PlaylistPage.fromMusicResponsiveListItemRenderer(it.musicResponsiveListItemRenderer)
                    }!!,
                continuation =
                    response.continuationContents.musicPlaylistShelfContinuation.continuations
                        ?.getContinuation(),
            )
        }

    /**
     * Execute a custom POST request to YouTube Music
     * In SimpMusic, I use this function to parsing Home, Playlist, Album data instead using [album], [playlist], [artist] function
     * @param browseId the browseId (such as "FEmusic_home", "VL$playlistId", etc.)
     * @param params the params
     * @param continuation the continuation token
     * @param country the country code
     * @param setLogin if true, the function will set the cookie and authentication header
     * @return a [Result]<[BrowseResponse]> object
     */
    suspend fun customQuery(
        browseId: String?,
        params: String? = null,
        continuation: String? = null,
        country: String? = null,
        setLogin: Boolean = true,
    ) = runCatching {
        ytMusic.browse(WEB_REMIX, browseId, params, continuation, country, setLogin).body<BrowseResponse>()
    }

    /**
     * Get the related data of a song from YouTube Music
     * @param videoId the videoId of song
     * @return a [Result]<[NextResponse]> object
     */
    suspend fun nextCustom(videoId: String) =
        runCatching {
            ytMusic.nextCustom(WEB_REMIX, videoId).body<NextResponse>()
        }

    /**
     * Get Skip Segments from SponsorBlock
     * @param videoId the videoId of song
     * @return a [Result]<[List]<[SkipSegments]>> object
     */
    suspend fun getSkipSegments(videoId: String): Result<List<SkipSegments>> =
        runCatching {
            ytMusic.getSkipSegments(videoId).body<List<SkipSegments>>()
        }

    suspend fun checkForGithubReleaseUpdate(): Result<GithubResponse> =
        runCatching {
            ytMusic.checkForGithubReleaseUpdate().body<GithubResponse>()
        }

    suspend fun checkForFdroidUpdate(): Result<FdroidResponse> =
        runCatching {
            ytMusic.checkForFdroidUpdate().body<FdroidResponse>()
        }

    suspend fun getAiArtistBlocklist(): Result<String> =
        runCatching {
            ytMusic.aiArtistBlocklist().bodyAsText()
        }

    /**
     * SHA-256 of our release signing certificates: F-Droid ships the APK we sign, so it pins our keys.
     * The field is either one inline value or a YAML list (`- <hex>` per line), e.g. after a key rotation.
     */
    suspend fun getFdroidSigningKeys(): Result<List<String>> =
        runCatching {
            val metadata = ytMusic.fdroidMetadata().bodyAsText()
            val field = checkNotNull(Regex("""AllowedAPKSigningKeys:((?:\s*-?\s*[0-9a-f]{64})+)""").find(metadata)).groupValues[1]
            Regex("[0-9a-f]{64}").findAll(field).map { it.value }.toList()
        }

    suspend fun newRelease(): Result<ExplorePage> =
        runCatching {
            val response =
                ytMusic.browse(WEB_REMIX, browseId = "FEmusic_new_releases").body<BrowseResponse>()
            ExplorePage(
                released =
                    response.contents
                        ?.singleColumnBrowseResultsRenderer
                        ?.tabs
                        ?.firstOrNull()
                        ?.tabRenderer
                        ?.content
                        ?.sectionListRenderer
                        ?.contents
                        ?.firstOrNull()
                        ?.musicCarouselShelfRenderer
                        ?.contents
                        ?.mapNotNull { it.musicTwoRowItemRenderer }
                        ?.mapNotNull(RelatedPage::fromMusicTwoRowItemRenderer)
                        .orEmpty()
                        .mapNotNull {
                            if (it.type == YTItemType.ALBUM) it as? AlbumItem else null
                        },
                musicVideo =
                    response.contents
                        ?.singleColumnBrowseResultsRenderer
                        ?.tabs
                        ?.firstOrNull()
                        ?.tabRenderer
                        ?.content
                        ?.sectionListRenderer
                        ?.contents
                        ?.lastOrNull()
                        ?.musicCarouselShelfRenderer
                        ?.contents
                        ?.mapNotNull {
                            it.musicTwoRowItemRenderer
                        }?.mapNotNull(
                            ArtistPage::fromMusicTwoRowItemRenderer,
                        ).orEmpty()
                        .mapNotNull {
                            if (it.type == YTItemType.VIDEO) it as? VideoItem else null
                        },
                // The same shelf released is read from above.
                releasedMoreEndpoint =
                    response.contents
                        ?.singleColumnBrowseResultsRenderer
                        ?.tabs
                        ?.firstOrNull()
                        ?.tabRenderer
                        ?.content
                        ?.sectionListRenderer
                        ?.contents
                        ?.firstOrNull()
                        ?.musicCarouselShelfRenderer
                        ?.header
                        ?.musicCarouselShelfBasicHeaderRenderer
                        ?.moreContentButton
                        ?.buttonRenderer
                        ?.navigationEndpoint
                        ?.browseEndpoint,
                // The same shelf musicVideo is read from above.
                musicVideoMoreEndpoint =
                    response.contents
                        ?.singleColumnBrowseResultsRenderer
                        ?.tabs
                        ?.firstOrNull()
                        ?.tabRenderer
                        ?.content
                        ?.sectionListRenderer
                        ?.contents
                        ?.lastOrNull()
                        ?.musicCarouselShelfRenderer
                        ?.header
                        ?.musicCarouselShelfBasicHeaderRenderer
                        ?.moreContentButton
                        ?.buttonRenderer
                        ?.navigationEndpoint
                        ?.browseEndpoint,
            )
        }

    suspend fun moodAndGenres(): Result<List<MoodAndGenres>> =
        runCatching {
            val response = ytMusic.browse(WEB_REMIX, browseId = "FEmusic_moods_and_genres").body<BrowseResponse>()
            response.contents
                ?.singleColumnBrowseResultsRenderer
                ?.tabs
                ?.firstOrNull()
                ?.tabRenderer
                ?.content
                ?.sectionListRenderer
                ?.contents!!
                .mapNotNull(MoodAndGenres.Companion::fromSectionListRendererContent)
        }

    suspend fun browse(
        browseId: String,
        params: String?,
        // The localized label YouTube puts ahead of a song's artists on mixed shelves ("Bài hát"
        // in Vietnamese). Left at its English default, every other language reads it as the artist.
        songString: String = "Song",
    ): Result<BrowseResult> =
        runCatching {
            val response = ytMusic.browse(WEB_REMIX, browseId = browseId, params = params).body<BrowseResponse>()
            BrowseResult(
                title =
                    response.header
                        ?.musicHeaderRenderer
                        ?.title
                        ?.runs
                        ?.firstOrNull()
                        ?.text,
                items =
                    response.contents
                        ?.singleColumnBrowseResultsRenderer
                        ?.tabs
                        ?.firstOrNull()
                        ?.tabRenderer
                        ?.content
                        ?.sectionListRenderer
                        ?.contents
                        ?.mapNotNull { browseSection(it, songString) }
                        .orEmpty(),
            )
        }

    // The shelf kinds Metrolist's YouTube.browse() reads — grid, carousel (immersive carousels land
    // here too, via @JsonNames), music shelf and playlist shelf — plus the mood buttons of the
    // FEmusic_moods_and_genres page. Anything else carries nothing a "More" page shows.
    private fun browseSection(
        content: SectionListRenderer.Content,
        songString: String,
    ): BrowseResult.Item? =
        when {
            content.gridRenderer != null -> {
                BrowseResult.Item(
                    title =
                        content.gridRenderer.header
                            ?.gridHeaderRenderer
                            ?.title
                            ?.runs
                            ?.firstOrNull()
                            ?.text,
                    items =
                        content.gridRenderer.items
                            .mapNotNull(GridRenderer.Item::musicTwoRowItemRenderer)
                            .mapNotNull { RelatedPage.fromMusicTwoRowItemRenderer(it, songString) },
                    moods =
                        content.gridRenderer.items
                            .mapNotNull(GridRenderer.Item::musicNavigationButtonRenderer)
                            .mapNotNull(MoodAndGenres.Companion::fromMusicNavigationButtonRenderer),
                )
            }

            content.musicCarouselShelfRenderer != null -> {
                BrowseResult.Item(
                    title =
                        content.musicCarouselShelfRenderer.header
                            ?.musicCarouselShelfBasicHeaderRenderer
                            ?.title
                            ?.runs
                            ?.firstOrNull()
                            ?.text,
                    items =
                        content.musicCarouselShelfRenderer.contents.mapNotNull { item ->
                            item.musicTwoRowItemRenderer?.let { RelatedPage.fromMusicTwoRowItemRenderer(it, songString) }
                                ?: item.musicResponsiveListItemRenderer?.let(::browseListItem)
                                ?: item.musicMultiRowListItemRenderer?.let(::browseEpisode)
                        },
                    moods =
                        content.musicCarouselShelfRenderer.contents
                            .mapNotNull(MusicCarouselShelfRenderer.Content::musicNavigationButtonRenderer)
                            .mapNotNull(MoodAndGenres.Companion::fromMusicNavigationButtonRenderer),
                )
            }

            content.musicShelfRenderer != null -> {
                BrowseResult.Item(
                    title =
                        content.musicShelfRenderer.title
                            ?.runs
                            ?.firstOrNull()
                            ?.text,
                    items =
                        content.musicShelfRenderer.contents.orEmpty().mapNotNull { item ->
                            item.musicResponsiveListItemRenderer?.let(::browseListItem)
                                ?: item.musicMultiRowListItemRenderer?.let(::browseEpisode)
                        },
                )
            }

            content.musicPlaylistShelfRenderer != null -> {
                BrowseResult.Item(
                    title = null,
                    items =
                        content.musicPlaylistShelfRenderer.contents.orEmpty().mapNotNull { item ->
                            item.musicResponsiveListItemRenderer?.let(::browseListItem)
                        },
                )
            }

            else -> {
                null
            }
        }

    // Metrolist tries a lenient library parser and then RelatedPage's. The search parser reads every
    // item kind but gives up on a row missing its menu or play button; RelatedPage's catches those
    // rows when they are plain tracks.
    private fun browseListItem(renderer: MusicResponsiveListItemRenderer): YTItem? =
        SearchPage.toYTItem(renderer) ?: RelatedPage.fromMusicResponsiveListItemRenderer(renderer)

    // A podcast episode, played like a track — the same fields HomeParser reads for one.
    private fun browseEpisode(row: MusicShelfRenderer.Content.MusicMultiRowListItemRenderer): YTItem? =
        SongItem(
            id = row.onTap?.watchEndpoint?.videoId ?: return null,
            title =
                row.title
                    ?.runs
                    ?.firstOrNull()
                    ?.text ?: return null,
            artists = emptyList(),
            thumbnail = row.thumbnail?.musicThumbnailRenderer?.getThumbnailUrl() ?: return null,
        )

    suspend fun getFullMetadata(videoId: String): Result<YouTubeInitialPage> =
        runCatching {
            val ytScrape = ytMusic.scrapeYouTube(videoId).body<String>()
            var response = ""
            val ksoupHtmlParser =
                KsoupHtmlParser(
                    object : KsoupHtmlHandler {
                        override fun onText(text: String) {
                            super.onText(text)
                            if (text.contains("var ytInitialPlayerResponse")) {
                                val temp = text.replace("var ytInitialPlayerResponse = ", "").dropLast(1)
                                Logger.d("Scrape", "Temp $temp")
                                response = temp.trimIndent()
                            }
                        }
                    },
                )
            ksoupHtmlParser.write(ytScrape)
            ksoupHtmlParser.end()
            val json = Json { ignoreUnknownKeys = true }
            return@runCatching json.decodeFromString<YouTubeInitialPage>(response)
        }

    suspend fun getLikedInfo(videoId: String): Result<LikeStatus> =
        runCatching {
            val response =
                ytMusic
                    .next(
                        WEB_REMIX,
                        videoId,
                        null,
                        null,
                        null,
                        null,
                        null,
                    ).body<NextAndroidMusicResponse>()
            val likeStatus =
                response.playerOverlays
                    ?.playerOverlayRenderer
                    ?.actions
                    ?.find { it.likeButtonRenderer != null }
                    ?.likeButtonRenderer
                    ?.likeStatus
                    ?.toLikeStatus()
            Logger.d("YouTube", "Like status: $likeStatus")
            return@runCatching likeStatus ?: LikeStatus.INDIFFERENT
        }

    suspend fun getSongInfo(videoId: String): Result<SongInfo> =
        runCatching {
            val ytNext = ytMusic.next(WEB, videoId, null, null, null, null, null).body<NextResponse>()
            val videoSecondary =
                ytNext.contents.twoColumnWatchNextResults
                    ?.results
                    ?.results
                    ?.content
                    ?.find {
                        it?.videoSecondaryInfoRenderer != null
                    }?.videoSecondaryInfoRenderer
            val videoPrimary =
                ytNext.contents.twoColumnWatchNextResults
                    ?.results
                    ?.results
                    ?.content
                    ?.find {
                        it?.videoPrimaryInfoRenderer != null
                    }?.videoPrimaryInfoRenderer
            val returnYouTubeDislikeResponse =
                ytMusic.returnYouTubeDislike(videoId).body<ReturnYouTubeDislikeResponse>()
            return@runCatching SongInfo(
                videoId = videoId,
                author =
                    videoSecondary?.owner?.videoOwnerRenderer?.title?.runs?.firstOrNull()?.text?.replace(
                        Regex(" - Topic| - Chủ đề|"),
                        "",
                    ),
                authorId =
                    videoSecondary
                        ?.owner
                        ?.videoOwnerRenderer
                        ?.navigationEndpoint
                        ?.browseEndpoint
                        ?.browseId,
                authorThumbnail =
                    videoSecondary
                        ?.owner
                        ?.videoOwnerRenderer
                        ?.thumbnail
                        ?.thumbnails
                        ?.find {
                            it.height == 48
                        }?.url
                        ?.replace("s48", "s960"),
                description = videoSecondary?.attributedDescription?.content,
                subscribers =
                    videoSecondary
                        ?.owner
                        ?.videoOwnerRenderer
                        ?.subscriberCountText
                        ?.simpleText,
                uploadDate = videoPrimary?.dateText?.simpleText,
                viewCount = returnYouTubeDislikeResponse.viewCount,
                like = returnYouTubeDislikeResponse.likes,
                dislike = returnYouTubeDislikeResponse.dislikes,
            )
            // Get author thumbnails, subscribers, description, like count
        }

    /**
     * A track's comments, from the Comments tab of YouTube Music's own watch page: the first page
     * and its header. Null when the track has none: comments turned off, or a live stream that only
     * has its chat. Signed in, the comments carry the like, dislike and reply commands.
     */
    suspend fun comments(videoId: String): Result<CommentsPage?> =
        runCatching {
            val next = ytMusic.next(WEB_REMIX, videoId, null, null, null, null).body<NextResponse>()
            val token = CommentsPageParser.commentsTabToken(next) ?: return@runCatching null
            CommentsPageParser
                .parse(ytMusic.next(WEB_REMIX, null, null, null, null, null, token).body<CommentsResponse>())
                .takeIf { it.header != null || it.comments.isNotEmpty() }
        }

    /** Whatever a comments token loads: the next page, a thread's replies, or more of them. */
    suspend fun commentsPage(token: String): Result<CommentsPage> =
        runCatching {
            CommentsPageParser.parse(ytMusic.next(WEB_REMIX, null, null, null, null, null, token).body<CommentsResponse>())
        }

    /** Posts a comment. The result is the comment as YouTube made it, or null when its answer did not carry it. */
    suspend fun createComment(
        createCommentParams: String,
        text: String,
    ): Result<CommentItem?> =
        runCatching {
            CommentsPageParser.parseCreated(ytMusic.createComment(createCommentParams, text).body<CommentsResponse>())
        }

    suspend fun createCommentReply(
        createReplyParams: String,
        text: String,
    ): Result<CommentItem?> =
        runCatching {
            CommentsPageParser.parseCreated(ytMusic.createCommentReply(createReplyParams, text).body<CommentsResponse>())
        }

    /**
     * YouTube Music's radio builder page. The tuning page and the region's artists come from
     * ANDROID_MUSIC signed out, since that client refuses the web cookie with HTTP 400. Signed in, the
     * artists are the account's own instead, read off the taste builder (`FEmusic_tastebuilder` on
     * WEB_REMIX); the region's list stays only when that comes back empty.
     */
    suspend fun radioBuilder(): Result<RadioBuilder> =
        runCatching {
            val page =
                RadioBuilderParser.parse(
                    Json.parseToJsonElement(ytMusic.radioBuilder(YouTubeClient.ANDROID_MUSIC, setLogin = false).bodyAsText()),
                ) ?: error("No radio builder in the response")
            // The signed-out seeds are the region's popular artists; a signed-in user gets their own
            // from the taste builder, which takes the web cookie.
            val tasteLists =
                if (ytMusic.cookie.isNullOrEmpty()) {
                    emptyList()
                } else {
                    runCatching {
                        RadioBuilderParser.parseTasteArtists(
                            Json.parseToJsonElement(
                                ytMusic.browse(WEB_REMIX, browseId = "FEmusic_tastebuilder", setLogin = true).bodyAsText(),
                            ),
                        )
                    }.onFailure { Logger.w(TAG, "Radio builder taste builder failed: ${it.message}") }
                        .getOrDefault(emptyList())
                }
            // The taste builder pads the account's own lists with lists headed by the very region list
            // the signed-out page gives (all 100 of them on the owner's account, from the 22nd list
            // on). Those lists go whole. The account's own show their first artist, as the web page
            // does, and the rest come in once it is picked, minus any region artist among them.
            val regional = page.seeds.mapTo(HashSet()) { it.token.removeSuffix("z") }
            val ownLists = tasteLists.filterNot { it.first().token.removeSuffix("z") in regional }
            val heads = ownLists.map { it.first() }.distinctBy { it.token }
            val related =
                ownLists.associate { list ->
                    list.first().token to list.drop(1).filterNot { it.token.removeSuffix("z") in regional }
                }
            Logger.i(
                TAG,
                "Radio builder: ${page.seeds.size} signed-out seeds, ${tasteLists.size} taste builder lists, " +
                    "${heads.size} of them the account's own with ${related.values.sumOf { it.size }} related artists",
            )
            if (heads.isEmpty()) page else page.copy(seeds = heads, related = related)
        }

    /**
     * Genres for the radio builder, read off the chips above the radios of [videoIds] (one `/next` each,
     * at once), in the order they first appear. A song whose radio fails just adds none.
     */
    suspend fun radioGenres(videoIds: List<String>): List<RadioSeed> =
        coroutineScope {
            videoIds
                .map { videoId ->
                    async {
                        runCatching {
                            RadioBuilderParser.parseGenreChips(
                                Json.parseToJsonElement(
                                    ytMusic.next(WEB_REMIX, videoId, "RDAMVM$videoId", null, null, null).bodyAsText(),
                                ),
                            )
                        }.onFailure { Logger.w(TAG, "Radio genres for a song failed: ${it.message}") }
                            .getOrDefault(emptyList())
                    }
                }.awaitAll()
                .flatten()
                .distinctBy { it.token }
        }

    /**
     * The genre chips YouTube puts above [videoId]'s radio, for one song. Unlike [radioGenres] a
     * failed request is a failure, not an empty list, so a lost connection is not stored as
     * "this song has no genre".
     */
    suspend fun songGenres(videoId: String): Result<List<RadioSeed>> =
        runCatching {
            RadioBuilderParser.parseGenreChips(
                Json.parseToJsonElement(
                    ytMusic.next(WEB_REMIX, videoId, "RDAMVM$videoId", null, null, null).bodyAsText(),
                ),
            )
        }

    /** Like, dislike, or undo either: [action] is the token the comment's toolbar carries for it. */
    suspend fun performCommentAction(action: String): Result<Unit> =
        runCatching {
            ytMusic.performCommentAction(action)
            Unit
        }

    private suspend fun getVisitorData(
        videoId: String,
        playlistId: String?,
    ): Triple<String, String, PlayerResponse.PlaybackTracking?> {
        try {
            val pId = if (playlistId?.startsWith("VL") == true) playlistId.removeRange(0..1) else playlistId
            val ghostRequest = ytMusic.ghostRequest(videoId, pId)
            val cookie =
                "PREF=hl=en&tz=UTC; SOCS=CAI; ${
                    ghostRequest.headers
                        .getAll("set-cookie")
                        ?.map {
                            it.split(";").first()
                        }?.filter {
                            it.lastOrNull() != '='
                        }?.joinToString("; ")
                }"
            var response = ""
            var data = ""
            val ksoupHtmlParser =
                KsoupHtmlParser(
                    object : KsoupHtmlHandler {
                        override fun onText(text: String) {
                            super.onText(text)
                            if (text.contains("var ytInitialPlayerResponse")) {
                                val temp = text.replace("var ytInitialPlayerResponse = ", "").split(";var").firstOrNull()
                                temp?.let {
                                    response = it.trimIndent()
                                }
                            } else if (text.contains("var ytInitialData = ")) {
                                val temp = text.replace("var ytInitialData = ", "").dropLast(1)
                                temp.let {
                                    data = it.trimIndent()
                                }
                            }
                        }
                    },
                )
            ksoupHtmlParser.write(ghostRequest.bodyAsText())
            ksoupHtmlParser.end()
            val ytInitialData = poTokenJsonDeserializer.decodeFromString<GhostResponse>(data)
            val ytInitialPlayerResponse = poTokenJsonDeserializer.decodeFromString<GhostResponse>(response)
            val playbackTracking = ytInitialPlayerResponse.playbackTracking
            val loggedIn =
                ytInitialData.responseContext.serviceTrackingParams
                    ?.find { it.service == "GFEEDBACK" }
                    ?.params
                    ?.find { it.key == "logged_in" }
                    ?.value == "1"
            Logger.d(TAG, "Logged In $loggedIn")
            val visitorData =
                ytInitialPlayerResponse.responseContext.serviceTrackingParams
                    ?.find { it.service == "GFEEDBACK" }
                    ?.params
                    ?.find { it.key == "visitor_data" }
                    ?.value
                    ?: ytInitialData.responseContext.webResponseContextExtensionData
                        ?.ytConfigData
                        ?.visitorData
            Logger.d(TAG, "Visitor Data $visitorData")
            Logger.d(TAG, "New Cookie $cookie")
            Logger.d(TAG, "Playback Tracking $playbackTracking")
            return Triple(cookie, visitorData ?: this@YouTube.visitorData ?: "", playbackTracking)
        } catch (e: Exception) {
            e.printStackTrace()
            return Triple("", "", null)
        }
    }

    /** [tempRes]'s playability reason in English: as given when the app language is English, else asked again. */
    private suspend fun englishPlayabilityReason(
        videoId: String,
        tempRes: PlayerResponse,
    ): String? =
        if (locale.hl == "en") {
            tempRes.playabilityStatus.reason
        } else {
            runCatching {
                ytMusic.player(WEB_REMIX, videoId, null, null, hl = "en").body<PlayerResponse>().playabilityStatus.reason
            }.getOrNull()
        }

    suspend fun newPipePlayer(
        videoId: String,
        tempRes: PlayerResponse,
        preferredAudioLanguage: String? = null,
    ): PlayerResponse? {
        val listUrlSig = mutableListOf<String>()
        var decodedSigResponse: PlayerResponse?
        var sigResponse: PlayerResponse?
        Logger.d(TAG, "YouTube TempRes ${tempRes.playabilityStatus}")
        val status = tempRes.playabilityStatus.status
        if (status != "OK") {
            // YouTube's own answer that the video cannot be played. Its reason is in the app
            // language, so it is read in English, where "Video unavailable" can be told from a
            // refusal that passes, such as "The page needs to be reloaded".
            if (status == "UNPLAYABLE" || status == "ERROR") {
                val reason = englishPlayabilityReason(videoId, tempRes)
                if (namesVideoAsGone(reason)) throw VideoUnavailableException(videoId, reason)
            }
            return null
        } else {
            sigResponse = tempRes
        }
        val streamsList = ytMusic.getNewPipePlayer(videoId).orderByAudioTrack(preferredAudioLanguage)
        if (streamsList.isEmpty()) return null

        decodedSigResponse =
            sigResponse.copy(
                streamingData =
                    sigResponse.streamingData?.copy(
                        formats =
                            sigResponse.streamingData.formats?.map { format ->
                                val url = streamsList.find { it.first == format.itag }?.second
                                format.copy(
                                    url = url,
                                    contentLength = url?.let(::contentLengthOf) ?: format.contentLength,
                                )
                            },
                        adaptiveFormats =
                            sigResponse.streamingData.adaptiveFormats.map { adaptiveFormats ->
                                val url = streamsList.find { it.first == adaptiveFormats.itag }?.second
                                adaptiveFormats.copy(
                                    url = url,
                                    contentLength = url?.let(::contentLengthOf) ?: adaptiveFormats.contentLength,
                                )
                            },
                        hlsManifestUrl = streamsList.firstOrNull { it.first == 96 }?.second,
                    ),
            )
        decodedSigResponse =
            decodedSigResponse.copy(
                streamingData =
                    decodedSigResponse.streamingData?.copy(
                        formats =
                            decodedSigResponse.streamingData.formats?.let { formats ->
                                val copy = formats.toMutableList()
                                streamsList
                                    .filter {
                                        isManifestUrl(it.second)
                                    }.forEach { manifest ->
                                        copy.add(
                                            PlayerResponse.StreamingData.Format(
                                                itag = manifest.first,
                                                url = manifest.second,
                                                mimeType = "",
                                                bitrate = 0,
                                                width = if (manifest.first == 96) 1920 else 1080,
                                                height = if (manifest.first == 96) 1080 else 720,
                                                contentLength = 0,
                                                quality = "",
                                                fps = 0,
                                                qualityLabel = "",
                                                averageBitrate = 0,
                                                audioQuality = "",
                                                approxDurationMs = "",
                                                audioSampleRate = 0,
                                                audioChannels = 0,
                                                loudnessDb = 0.0,
                                                lastModified = 0,
                                                signatureCipher = "",
                                            ),
                                        )
                                    }
                                copy.filter { it.itag != 0 }
                                copy
                            },
                    ),
            )
        listUrlSig.addAll(
            (
                decodedSigResponse
                    .streamingData
                    ?.adaptiveFormats
                    ?.mapNotNull { it.url }
                    ?.toMutableList() ?: mutableListOf()
            ).apply {
                decodedSigResponse
                    .streamingData
                    ?.formats
                    ?.mapNotNull { it.url }
                    ?.let { addAll(it) }
            },
        )
        listUrlSig.forEach {
            Logger.d(TAG, "YouTube NewPipe URL $it")
        }
        val randomUrl = listUrlSig.randomOrNull() ?: return null
        if (listUrlSig.isNotEmpty() && !is403Url(randomUrl)) {
            Logger.d(TAG, "YouTube NewPipe Found URL $randomUrl")
            return decodedSigResponse
        } else {
            Logger.d(TAG, "YouTube NewPipe No URL Found")
            return null
        }
    }

    fun isManifestUrl(url: String): Boolean = url.contains(".m3u8") || url.contains(".mpd") || url.contains("manifest")

    /**
     * The HLS playlist a live broadcast plays from — see [Ytmusic.liveStreamPlayer] for which
     * client asks for it and why. Read as plain JSON: only one field is needed, and that client's
     * response is not guaranteed to fit [PlayerResponse]'s non-null fields.
     */
    private suspend fun liveStreamHlsUrl(videoId: String): String? =
        runCatching {
            // A fresh visitor id every time, fetched without the session (sw.js_data sends no
            // cookie), so this cookie-less request stays anonymous end to end — see
            // Ytmusic.liveStreamPlayer.
            val anonymousVisitorData =
                visitorData() ?: run {
                    Logger.w(TAG, "No anonymous visitorData for the live stream request of $videoId")
                    return@runCatching null
                }
            val response = ytMusic.liveStreamPlayer(videoId, anonymousVisitorData).body<JsonObject>()
            val status =
                response["playabilityStatus"]
                    ?.jsonObject
                    ?.get("status")
                    ?.jsonPrimitive
                    ?.contentOrNull
            if (status != "OK") {
                Logger.w(TAG, "Live stream request for $videoId: $status")
                return@runCatching null
            }
            response["streamingData"]
                ?.jsonObject
                ?.get("hlsManifestUrl")
                ?.jsonPrimitive
                ?.contentOrNull
        }.onFailure {
            Logger.w(TAG, "Live stream request failed for $videoId: ${it.message}")
        }.getOrNull()
            ?.also { Logger.d(TAG, "live HLS from the Android client for $videoId") }

    /**
     * This response reduced to what a live broadcast plays from: its HLS playlist and nothing else.
     * The fixed-length formats are dropped so nothing downstream picks one by mistake, and the status
     * reads OK because the playlist came from an extractor even when this client was refused.
     */
    private fun PlayerResponse.asLiveStream(liveHlsUrl: String): PlayerResponse =
        copy(
            playabilityStatus = playabilityStatus.copy(status = "OK", reason = null),
            streamingData =
                (
                    streamingData ?: PlayerResponse.StreamingData(
                        hlsManifestUrl = null,
                        formats = null,
                        adaptiveFormats = emptyList(),
                        expiresInSeconds = 0,
                    )
                ).copy(
                    hlsManifestUrl = liveHlsUrl,
                    formats = emptyList(),
                    adaptiveFormats = emptyList(),
                ),
        )

    /**
     * Android's `Extractor.newPipePlayer` and the checks around it, tier for tier, where PipePipe and
     * BravePipe (JVM libraries) cannot run: PipePipe with challenges solved on the device, PipePipe with
     * challenges solved at api.pipepipe.dev, then BravePipe. Whichever tier answers, one random link
     * must then not be refused, as [newPipePlayer] requires; links are ordered by audio track the same
     * way ([orderByAudioTrack]).
     */
    private suspend fun nativeStreams(
        videoId: String,
        cpn: String,
        preferredAudioLanguage: String?,
    ): Triple<String?, PlayerResponse, MediaType> {
        val answer =
            pipePipeTier(videoId, cpn, NativeCipher.LOCAL)
                ?: pipePipeTier(videoId, cpn, NativeCipher.API)
                ?: braveTier(videoId, cpn)
                ?: throw RuntimeException("No URL found")
        val thumb = answer.videoDetails?.thumbnail?.thumbnails?.firstOrNull()
        val type = if (thumb != null && thumb.width == thumb.height) MediaType.Song else MediaType.Video
        // A live broadcast plays from its HLS playlist: no fixed-length links to order or check.
        if (answer.videoDetails?.isLive == true) return Triple(cpn, answer, type)
        val data = answer.streamingData ?: throw RuntimeException("No URL found")
        val ordered =
            answer.copy(
                streamingData =
                    data.copy(
                        adaptiveFormats =
                            data.adaptiveFormats.sortedBy { format ->
                                format.url?.let { audioTrackRank(it, preferredAudioLanguage) } ?: Int.MAX_VALUE
                            },
                    ),
            )
        val links =
            ordered.streamingData
                ?.let { it.adaptiveFormats + it.formats.orEmpty() }
                .orEmpty()
                .mapNotNull { it.url }
        val randomUrl = links.randomOrNull() ?: throw RuntimeException("No URL found")
        if (ytMusic.is403Url(randomUrl)) {
            Logger.d(EXTRACTOR_TAG, "YouTube NewPipe No URL Found")
            throw RuntimeException("No URL found")
        }
        return Triple(cpn, ordered, type)
    }

    /**
     * One PipePipe extraction (`YoutubeStreamExtractor.onFetchPage` + `extractDirectFormats`): its
     * VISIONOS player, the WEB_REMIX supplement scanned first so its itags win, then the checks
     * `Extractor.pipePipeStreams` makes: the audio and video itags the app plays must be there, and a
     * HEAD on one of those links must answer 2xx. A rejected link from the device tier makes the
     * Faraday table refresh, as only that table can go stale. Null hands over to the next tier.
     */
    private suspend fun pipePipeTier(
        videoId: String,
        cpn: String,
        cipher: NativeCipher,
    ): PlayerResponse? {
        val tier = if (cipher == NativeCipher.LOCAL) "local" else "pipepipe.dev"
        return try {
            val visionOs = visionOsResponse(VisionOsShape.PIPEPIPE, videoId, cpn)
            if (visionOs.videoDetails?.isLive == true) {
                ExtractSource.record(videoId, "PipePipe · $tier · live")
                return visionOs
            }
            val remix = webRemixFormats(ytMusic, videoId, cipher) ?: throw RuntimeException("WEB_REMIX links could not be decoded")
            val data = visionOs.streamingData ?: throw RuntimeException("YouTube streaming data is missing")
            val merged = visionOs.copy(streamingData = data.copy(adaptiveFormats = remix.formats + data.adaptiveFormats))
            val links = merged.streamingData?.adaptiveFormats.orEmpty().mapNotNull { f -> f.url?.let { f.itag to it } }
            val itags = links.map { it.first }
            if (!(itags.any { it in ITAG.AUDIO } && itags.any { it in ITAG.VIDEO })) {
                Logger.d(EXTRACTOR_TAG, "PipePipe[$tier] missing required itags for $videoId (got=$itags)")
                return null
            }
            val candidate = links.filter { it.first in ITAG.AUDIO + ITAG.VIDEO }.randomOrNull()
            if (candidate == null || ytMusic.headStatus(candidate.second)?.let { it in 200..299 } != true) {
                Logger.d(EXTRACTOR_TAG, "PipePipe[$tier] stream URL HEAD check failed (non 2xx) for $videoId")
                if (cipher == NativeCipher.LOCAL) invalidateLocalCipher()
                return null
            }
            val label = if (cipher == NativeCipher.LOCAL) remix.decodedBy ?: "local" else "pipepipe.dev"
            ExtractSource.record(videoId, "PipePipe · $label")
            Logger.d(EXTRACTOR_TAG, "extract source=PipePipe[$tier] itags=$itags for $videoId")
            merged
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (e: Exception) {
            Logger.w(EXTRACTOR_TAG, "PipePipe[$tier] extractor failed for $videoId: ${e.message}")
            null
        }
    }

    /** BravePipe's extraction (`YoutubeStreamExtractor.onFetchPage`): its VISIONOS player alone. */
    private suspend fun braveTier(
        videoId: String,
        cpn: String,
    ): PlayerResponse? =
        try {
            visionOsResponse(VisionOsShape.BRAVEPIPE, videoId, cpn).also { response ->
                val live = response.videoDetails?.isLive == true
                ExtractSource.record(videoId, if (live) "BravePipe · live" else "BravePipe")
                Logger.d(
                    EXTRACTOR_TAG,
                    "extract source=BravePipe itags=${response.streamingData?.adaptiveFormats.orEmpty().map { it.itag }} for $videoId",
                )
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (e: Exception) {
            Logger.w(EXTRACTOR_TAG, "BravePipe extractor failed for $videoId: ${e.message}")
            null
        }

    /**
     * A VISIONOS player response for [shape], refused unless playable (`checkPlayabilityStatus`),
     * with the request's cpn appended to every direct link, as `createDirectItag` and
     * `buildAndAddItagInfoToList` do. Their s/n decoding has nothing to do here: VISIONOS links carry
     * neither (measured 2026-12-16).
     */
    private suspend fun visionOsResponse(
        shape: VisionOsShape,
        videoId: String,
        cpn: String,
    ): PlayerResponse {
        val response = ytMusic.nativePlayer(shape, videoId, cpn).body<PlayerResponse>()
        check(response.playabilityStatus.status == "OK") {
            response.playabilityStatus.reason ?: "VISIONOS player response is not valid"
        }
        return response.copy(
            streamingData =
                response.streamingData?.let { data ->
                    data.copy(
                        adaptiveFormats =
                            data.adaptiveFormats.map { format ->
                                format.url?.let { format.copy(url = "$it&cpn=$cpn") } ?: format
                            },
                    )
                },
        )
    }

    @OptIn(ExperimentalTime::class)
    suspend fun player(
        videoId: String,
        playlistId: String? = null,
        noLogIn: Boolean = false,
        preferredAudioLanguage: String? = null,
    ): Result<Triple<String?, PlayerResponse, MediaType>> =
        runCatching {
            val cpn =
                (1..16)
                    .map {
                        "abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789-_"[
                            Random.nextInt(
                                0,
                                64,
                            ),
                        ]
                    }.joinToString("")

            if (playsNatively) return@runCatching nativeStreams(videoId, cpn, preferredAudioLanguage)

            var decodedSigResponse: PlayerResponse? = null
            val tempRes =
                ytMusic
                    .player(
                        WEB_REMIX,
                        videoId,
                        playlistId,
                        cpn,
                        signatureTimestamp =
                            run {
                                val today = Clock.System.todayIn(TimeZone.UTC)
                                val epoch =
                                    Instant
                                        .fromEpochSeconds(0)
                                        .toLocalDateTime(TimeZone.UTC)
                                        .date
                                epoch.daysUntil(today)
                            },
                    ).body<PlayerResponse>()
                    .let {
                        val fexp =
                            it.streamingData
                                ?.serverAbrStreamingUrl
                                ?.toKmpUri()
                                ?.getQueryParameter("fexp")
                        val playbackTracking = it.playbackTracking
                        it.copy(
                            playbackTracking =
                                playbackTracking?.copy(
                                    atrUrl =
                                        playbackTracking.atrUrl?.copy(
                                            baseUrl =
                                                playbackTracking.atrUrl.baseUrl
                                                    ?.toKmpUri()
                                                    ?.buildUpon()
                                                    ?.apply {
                                                        if (fexp != null) {
                                                            appendQueryParameter("fexp", fexp)
                                                        }
                                                    }?.build()
                                                    ?.toString(),
                                        ),
                                    videostatsPlaybackUrl =
                                        playbackTracking.videostatsPlaybackUrl?.copy(
                                            baseUrl =
                                                playbackTracking.videostatsPlaybackUrl.baseUrl
                                                    ?.toKmpUri()
                                                    ?.buildUpon()
                                                    ?.apply {
                                                        if (fexp != null) {
                                                            appendQueryParameter("fexp", fexp)
                                                        }
                                                    }?.build()
                                                    ?.toString(),
                                        ),
                                    videostatsWatchtimeUrl =
                                        playbackTracking.videostatsWatchtimeUrl?.copy(
                                            baseUrl =
                                                playbackTracking.videostatsWatchtimeUrl.baseUrl
                                                    ?.toKmpUri()
                                                    ?.buildUpon()
                                                    ?.apply {
                                                        if (fexp != null) {
                                                            appendQueryParameter("fexp", fexp)
                                                        }
                                                    }?.build()
                                                    ?.toString(),
                                        ),
                                ),
                        )
                    }

            // A live broadcast has no fixed-length formats to decode: it plays from one HLS
            // playlist. videoDetails is present even on a response this client was refused, so the
            // check comes before anything that requires an OK status.
            if (tempRes.videoDetails?.isLive == true) {
                // tempRes carries an hlsManifestUrl of its own, and it is deliberately not used: the
                // web clients' live playlists load, but every segment is refused with 403.
                val liveHlsUrl =
                    liveStreamHlsUrl(videoId)
                        ?: ytMusic.getLiveHlsUrl(videoId)
                        ?: throw RuntimeException("No live HLS URL found for $videoId")
                return@runCatching Triple(cpn, tempRes.asLiveStream(liveHlsUrl), MediaType.Video)
            }

            val response = newPipePlayer(videoId, tempRes, preferredAudioLanguage)
            if (response != null) {
                decodedSigResponse = response
                Logger.d(TAG, "YouTube Player found URL")
            } else {
                Logger.d(TAG, "YouTube Player no URL found")
            }
            if (decodedSigResponse == null) throw RuntimeException("No URL found")
            val firstThumb =
                decodedSigResponse.videoDetails
                    ?.thumbnail
                    ?.thumbnails
                    ?.firstOrNull()
            val thumbnails =
                if (firstThumb?.height == firstThumb?.width && firstThumb != null) MediaType.Song else MediaType.Video
            return@runCatching Triple(
                cpn,
                decodedSigResponse.copy(
                    videoDetails = decodedSigResponse.videoDetails?.copy(),
                    playbackTracking = decodedSigResponse.playbackTracking,
                ),
                thumbnails,
            )
        }

    suspend fun updateWatchTime(
        watchtimeUrl: String,
        watchtimeList: ArrayList<Float>,
        cpn: String,
        playlistId: String?,
    ): Result<Int> =
        runCatching {
            val et = watchtimeList.takeLast(2).joinToString(",")
            val watchtime = watchtimeList.dropLast(1).takeLast(2).joinToString(",")
            ytMusic.initPlayback(watchtimeUrl, cpn, mapOf("st" to watchtime, "et" to et), playlistId).status.value.let { status ->
                if (status == 204) {
                    Logger.d(TAG, "watchtime done")
                }
                return@runCatching status
            }
        }

    suspend fun updateWatchTimeFull(
        watchtimeUrl: String,
        cpn: String,
        playlistId: String?,
    ): Result<Int> =
        runCatching {
            val regex = Regex("len=([^&]+)")
            val length =
                regex
                    .find(watchtimeUrl)
                    ?.groupValues
                    ?.firstOrNull()
                    ?.drop(4) ?: "0"
            Logger.d(TAG, length)
            ytMusic.initPlayback(watchtimeUrl, cpn, mapOf("st" to length, "et" to length), playlistId).status.value.let { status ->
                if (status == 204) {
                    Logger.d(TAG, "watchtime full done")
                }
                return@runCatching status
            }
        }

    /**
     * @return [Pair<Int, Float>]
     * Int: status code
     * Float: second watchtime
     * First watchtime is 5.54
     */
    suspend fun initPlayback(
        playbackUrl: String,
        atrUrl: String,
        watchtimeUrl: String,
        cpn: String,
        playlistId: String?,
    ): Result<Pair<Int, Float>> {
        Logger.d(TAG, "playbackUrl $playbackUrl")
        Logger.d(TAG, "atrUrl $atrUrl")
        Logger.d(TAG, "watchtimeUrl $watchtimeUrl")
        return runCatching {
            ytMusic.initPlayback(playbackUrl, cpn, null, playlistId).status.value.let { status ->
                if (status == 204) {
                    Logger.d(TAG, "playback done")
                    ytMusic.initPlayback(watchtimeUrl, cpn, mapOf("st" to "0", "et" to "5.54"), playlistId).status.value.let { firstWatchTime ->
                        if (firstWatchTime == 204) {
                            Logger.d(TAG, "first watchtime done")
                            delay(5000)
                            ytMusic.atr(atrUrl, cpn, null, playlistId).status.value.let { atr ->
                                if (atr == 204) {
                                    Logger.d(TAG, "atr done")
                                    delay(500)
                                    val secondWatchTime = (round(Random.nextFloat() * 100.0) / 100.0).toFloat() + 12f
                                    ytMusic
                                        .initPlayback(
                                            watchtimeUrl,
                                            cpn,
                                            mapOf<String, String>("st" to "0,5.54", "et" to "5.54,$secondWatchTime"),
                                            playlistId,
                                        ).status.value
                                        .let { watchtime ->
                                            if (watchtime == 204) {
                                                Logger.d(TAG, "watchtime done")
                                                return@runCatching Pair(watchtime, secondWatchTime)
                                            } else {
                                                return@runCatching Pair(watchtime, secondWatchTime)
                                            }
                                        }
                                } else {
                                    return@runCatching Pair(atr, 0f)
                                }
                            }
                        } else {
                            return@runCatching Pair(firstWatchTime, 0f)
                        }
                    }
                } else {
                    return@runCatching Pair(status, 0f)
                }
            }
        }
    }

    suspend fun nextYouTubePlaylists(continuation: String): Result<Pair<List<MusicTwoRowItemRenderer>, String?>> =
        runCatching {
            val res =
                ytMusic
                    .nextCtoken(
                        WEB_REMIX,
                        continuation,
                    )
            Logger.d(TAG, "Next Playlists ${res.bodyAsText()}")
            val response = res.body<BrowseResponse>()
            Pair(
                response
                    .continuationContents
                    ?.gridContinuation
                    ?.items
                    ?.mapNotNull { it.musicTwoRowItemRenderer } ?: emptyList(),
                response.continuationContents
                    ?.gridContinuation
                    ?.continuations
                    ?.getContinuation(),
            )
        }

    suspend fun next(
        endpoint: WatchEndpoint,
        continuation: String? = null,
    ): Result<NextResult> =
        runCatching {
            val response =
                ytMusic
                    .next(
                        WEB_REMIX,
                        endpoint.videoId,
                        endpoint.playlistId,
                        endpoint.playlistSetVideoId,
                        endpoint.index,
                        endpoint.params,
                        continuation,
                    ).body<NextResponse>()
            val playlistPanelRenderer =
                response.continuationContents?.playlistPanelContinuation
                    ?: response.contents.singleColumnMusicWatchNextResultsRenderer
                        ?.tabbedRenderer
                        ?.watchNextTabbedResultsRenderer
                        ?.tabs
                        ?.firstOrNull()
                        ?.tabRenderer
                        ?.content
                        ?.musicQueueRenderer
                        ?.content
                        ?.playlistPanelRenderer
            if (playlistPanelRenderer != null) {
                // load automix items
                if (playlistPanelRenderer.contents
                        .lastOrNull()
                        ?.automixPreviewVideoRenderer
                        ?.content
                        ?.automixPlaylistVideoRenderer
                        ?.navigationEndpoint
                        ?.watchPlaylistEndpoint !=
                    null
                ) {
                    return@runCatching next(
                        playlistPanelRenderer.contents
                            .lastOrNull()
                            ?.automixPreviewVideoRenderer
                            ?.content
                            ?.automixPlaylistVideoRenderer
                            ?.navigationEndpoint
                            ?.watchPlaylistEndpoint!!,
                    ).getOrThrow()
                        .let { result ->
                            result.copy(
                                title = playlistPanelRenderer.title,
                                items =
                                    playlistPanelRenderer.contents.mapNotNull(NextPage::fromPlaylistPanelContent) +
                                        result.items,
                                lyricsEndpoint =
                                    response.contents.singleColumnMusicWatchNextResultsRenderer
                                        ?.tabbedRenderer
                                        ?.watchNextTabbedResultsRenderer
                                        ?.tabs
                                        ?.getOrNull(
                                            1,
                                        )?.tabRenderer
                                        ?.endpoint
                                        ?.browseEndpoint,
                                relatedEndpoint =
                                    response.contents.singleColumnMusicWatchNextResultsRenderer
                                        ?.tabbedRenderer
                                        ?.watchNextTabbedResultsRenderer
                                        ?.tabs
                                        ?.getOrNull(
                                            2,
                                        )?.tabRenderer
                                        ?.endpoint
                                        ?.browseEndpoint,
                                currentIndex = playlistPanelRenderer.currentIndex,
                                endpoint =
                                    playlistPanelRenderer.contents
                                        .lastOrNull()
                                        ?.automixPreviewVideoRenderer
                                        ?.content
                                        ?.automixPlaylistVideoRenderer
                                        ?.navigationEndpoint
                                        ?.watchPlaylistEndpoint!!,
                            )
                        }
                }
//        else if (playlistPanelRenderer.contents.firstOrNull()?.playlistPanelVideoRenderer?.navigationEndpoint?.watchPlaylistEndpoint != null) {
//
//        }
                return@runCatching NextResult(
                    title = playlistPanelRenderer.title,
                    items = playlistPanelRenderer.contents.mapNotNull(NextPage::fromPlaylistPanelContent),
                    currentIndex = playlistPanelRenderer.currentIndex,
                    lyricsEndpoint =
                        response.contents.singleColumnMusicWatchNextResultsRenderer
                            ?.tabbedRenderer
                            ?.watchNextTabbedResultsRenderer
                            ?.tabs
                            ?.getOrNull(
                                1,
                            )?.tabRenderer
                            ?.endpoint
                            ?.browseEndpoint,
                    relatedEndpoint =
                        response.contents.singleColumnMusicWatchNextResultsRenderer
                            ?.tabbedRenderer
                            ?.watchNextTabbedResultsRenderer
                            ?.tabs
                            ?.getOrNull(
                                2,
                            )?.tabRenderer
                            ?.endpoint
                            ?.browseEndpoint,
                    continuation = playlistPanelRenderer.continuations?.getContinuation(),
                    endpoint = endpoint,
                )
            } else {
                val musicPlaylistShelfContinuation = response.continuationContents?.musicPlaylistShelfContinuation!!
                return@runCatching NextResult(
                    items =
                        musicPlaylistShelfContinuation.contents.mapNotNull {
                            it.musicResponsiveListItemRenderer?.let { renderer ->
                                NextPage.fromMusicResponsiveListItemRenderer(renderer)
                            }
                        },
                    continuation =
                        musicPlaylistShelfContinuation.continuations
                            ?.firstOrNull()
                            ?.nextContinuationData
                            ?.continuation,
                    endpoint =
                        WatchEndpoint(
                            videoId = null,
                            playlistId = null,
                            playlistSetVideoId = null,
                            params = null,
                            index = null,
                            watchEndpointMusicSupportedConfigs = null,
                        ),
                )
            }
        }

    suspend fun lyrics(endpoint: BrowseEndpoint): Result<String?> =
        runCatching {
            val response = ytMusic.browse(WEB_REMIX, endpoint.browseId, endpoint.params).body<BrowseResponse>()
            response.contents
                ?.sectionListRenderer
                ?.contents
                ?.firstOrNull()
                ?.musicDescriptionShelfRenderer
                ?.description
                ?.runs
                ?.firstOrNull()
                ?.text
        }

    suspend fun queue(
        videoIds: List<String>? = null,
        playlistId: String? = null,
    ): Result<List<SongItem>> =
        runCatching {
            ytMusic
                .getQueue(WEB_REMIX, videoIds, playlistId)
                .body<GetQueueResponse>()
                .queueDatas
                .mapNotNull {
                    it.content.playlistPanelVideoRenderer?.let { renderer ->
                        NextPage.fromPlaylistPanelVideoRenderer(renderer)
                    }
                }
        }

    suspend fun visitorData(): String? =
        try {
            Json
                .parseToJsonElement(ytMusic.getSwJsData().bodyAsText().substring(5))
                .jsonArray[0]
                .jsonArray[2]
                .jsonArray
                .first { (it as? JsonPrimitive)?.content?.let(VISITOR_DATA_REGEX::containsMatchIn) == true }
                .jsonPrimitive.content
        } catch (e: Exception) {
            e.printStackTrace()
            null
        }

    suspend fun accountInfo(
        cookie: String,
        authUser: Int,
        pageId: String?,
    ): Result<AccountInfo?> =
        runCatching {
            ytMusic
                .accountMenu(WEB_REMIX, cookie, authUser, pageId)
                .apply {
                    Logger.d(TAG, this.bodyAsText())
                }.body<AccountMenuResponse>()
                .actions[0]
                .openPopupAction.popup.multiPageMenuRenderer.header
                ?.activeAccountHeaderRenderer
                ?.toAccountInfo()
        }

    suspend fun getAccountListWithPageId(customCookie: String): Result<List<AccountInfo>> =
        runCatching {
            val res =
                ytMusic
                    .getAccountSwitcherEndpoint(customCookie)
                    .bodyAsText()
                    .removePrefix(")]}'\n")
            val accountSwitcherEndpointResponse = ytMusic.normalJson.decodeFromString<AccountSwitcherEndpointResponse>(res)
            Logger.d(TAG, "Account List Response: $accountSwitcherEndpointResponse")
            accountSwitcherEndpointResponse.toListAccountInfo()
        }

    suspend fun pipeStream(
        videoId: String,
        pipedInstance: String,
    ) = runCatching {
        ytMusic.pipedStreams(videoId, pipedInstance).body<PipedResponse>()
    }

    suspend fun getLibraryPlaylists() =
        runCatching {
            ytMusic.browse(WEB_REMIX, "FEmusic_liked_playlists", setLogin = true).body<BrowseResponse>()
        }

    suspend fun getMixedForYou() =
        runCatching {
            ytMusic.browse(WEB_REMIX, "FEmusic_mixed_for_you", setLogin = true).body<BrowseResponse>()
        }

    @JvmInline
    value class SearchFilter(
        val value: String,
    ) {
        companion object {
            val FILTER_SONG: SearchFilter = SearchFilter("EgWKAQIIAWoKEAkQBRAKEAMQBA%3D%3D")
            val FILTER_VIDEO: SearchFilter = SearchFilter("EgWKAQIQAWoKEAkQChAFEAMQBA%3D%3D")
            val FILTER_ALBUM: SearchFilter = SearchFilter("EgWKAQIYAWoKEAkQChAFEAMQBA%3D%3D")
            val FILTER_ARTIST: SearchFilter = SearchFilter("EgWKAQIgAWoKEAkQChAFEAMQBA%3D%3D")
            val FILTER_FEATURED_PLAYLIST: SearchFilter = SearchFilter("EgeKAQQoADgBagwQDhAKEAMQBRAJEAQ%3D")
            val FILTER_COMMUNITY_PLAYLIST: SearchFilter = SearchFilter("EgeKAQQoAEABagoQAxAEEAoQCRAF")
            val FILTER_PODCAST: SearchFilter = SearchFilter("EgWKAQJQAWoIEBAQERADEBU%3D")
        }
    }

    /**
     * The page of YouTube Music a link of its own opens, null for a link that leads to none.
     * Only links of music.youtube.com: one of www.youtube.com comes back as it was sent.
     */
    suspend fun resolveUrl(url: String) =
        runCatching {
            ytMusic
                .resolveUrl(WEB_REMIX, url)
                .body<ResolveUrlResponse>()
                .endpoint
                ?.browseEndpoint
        }

    suspend fun getYTMusicSearchSuggestions(query: String) =
        runCatching {
            val response = ytMusic.getSearchSuggestions(WEB_REMIX, query).body<GetSearchSuggestionsResponse>()
            SearchSuggestions(
                queries =
                    response.contents
                        ?.getOrNull(0)
                        ?.searchSuggestionsSectionRenderer
                        ?.contents
                        ?.mapNotNull { content ->
                            content.searchSuggestionRenderer
                                ?.suggestion
                                ?.runs
                                ?.joinToString(separator = "") { it.text }
                        }.orEmpty(),
                recommendedItems =
                    response.contents
                        ?.getOrNull(1)
                        ?.searchSuggestionsSectionRenderer
                        ?.contents
                        ?.mapNotNull {
                            it.musicResponsiveListItemRenderer?.let { renderer ->
                                SearchSuggestionPage.fromMusicResponsiveListItemRenderer(renderer)
                            }
                        }.orEmpty(),
            )
        }

    /**
     * The video's transcript, with its translation into [preferLang]. A track people wrote comes first. One
     * YouTube generated itself (`kind` "asr") is taken only with [allowAutoGenerated]; without either, this
     * fails as for a video with no transcript.
     */
    suspend fun getYouTubeCaption(
        videoId: String,
        preferLang: String,
        allowAutoGenerated: Boolean = false,
    ) = runCatching {
        val ytWeb = ytMusic.player(WEB, videoId, null, null).body<YouTubeInitialPage>()
        val tracks = ytWeb.captions?.playerCaptionsTracklistRenderer?.captionTracks.orEmpty()
        val track = tracks.firstOrNull { it.kind != "asr" } ?: if (allowAutoGenerated) tracks.firstOrNull() else null
        val baseUrl = track?.baseUrl?.replace("&fmt=srv3", "") ?: error("No transcript for $videoId")
        val baseCaption =
            ytMusic
                .getYouTubeCaption(baseUrl)
                .body<Transcript>()
                .tryDecodeText()
        val translateCaption =
            try {
                ytMusic
                    .getYouTubeCaption("$baseUrl&tlang=$preferLang")
                    .body<Transcript>()
                    .tryDecodeText()
            } catch (e: Exception) {
                e.printStackTrace()
                null
            }
        return@runCatching baseCaption to translateCaption
    }

    suspend fun scrapeYouTube(videoId: String) =
        runCatching {
            ytMusic.scrapeYouTube(videoId).body<String>()
        }

    suspend fun removeItemYouTubePlaylist(
        playlistId: String,
        videoId: String,
        setVideoId: String,
    ) = runCatching {
        ytMusic.removeItemYouTubePlaylist(playlistId, videoId, setVideoId).status.value
    }

    suspend fun addPlaylistItem(
        playlistId: String,
        videoId: String,
    ) = runCatching {
        ytMusic.addItemYouTubePlaylist(playlistId, videoId).body<AddItemYouTubePlaylistResponse>()
    }

    /**
     * Move a playlist item before another item in a YouTube playlist.
     * @param playlistId The YouTube playlist ID
     * @param setVideoId The setVideoId of the item to move
     * @param movedSetVideoIdSuccessor The setVideoId of the item that should come AFTER the moved item.
     *        If null, the item is moved to the end of the playlist.
     * @return Result<Int> HTTP status code
     */
    suspend fun movePlaylistItem(
        playlistId: String,
        setVideoId: String,
        movedSetVideoIdSuccessor: String? = null,
    ) = runCatching {
        ytMusic.moveItemYouTubePlaylist(playlistId, setVideoId, movedSetVideoIdSuccessor).status.value
    }

    suspend fun editPlaylist(
        playlistId: String,
        title: String,
    ) = runCatching {
        ytMusic.editYouTubePlaylist(playlistId, title).status.value
    }

    /**
     * Puts a custom cover on a YouTube Music playlist.
     *
     * Three legs, because that is what the web client does: reserve a resumable upload slot, send
     * the bytes, then attach the returned blob to the playlist. The upload id comes back as a
     * response HEADER (`x-guploader-uploadid`) with an empty body, which is easy to miss.
     *
     * Returns the HTTP status of the final attach, the same way [editPlaylist] does — the response
     * body is a fresh playlist header, and nothing here needs to read it back.
     */
    suspend fun setPlaylistCustomThumbnail(
        playlistId: String,
        image: ByteArray,
    ) = runCatching {
        val uploadId =
            ytMusic
                .getPlaylistThumbnailUploadSlot(image.size)
                .headers["x-guploader-uploadid"]
                ?: throw IllegalStateException("No upload id returned for playlist thumbnail")
        // bodyAsText + manual decode, NOT body<T>(): this endpoint answers with JSON but does not
        // label it as such — the response carries an html content type — so ContentNegotiation
        // never engages and body<T>() fails with "expected ImageUploadResponse but was
        // SourceByteReadChannel" on an otherwise perfectly good 200.
        val blobId =
            Json { ignoreUnknownKeys = true }
                .decodeFromString<ImageUploadResponse>(
                    ytMusic.uploadPlaylistThumbnail(uploadId, image).bodyAsText(),
                ).encryptedBlobId
        ytMusic.setYouTubePlaylistCustomThumbnail(playlistId, blobId).status.value
    }

    suspend fun createPlaylist(
        title: String,
        listVideoId: List<String>?,
    ) = runCatching {
        ytMusic.createYouTubePlaylist(title, listVideoId).body<CreatePlaylistResponse>()
    }

    /**
     * Subscribes the signed-in account to a channel.
     *
     * Returns the HTTP status rather than a parsed body, the same way the like endpoints do —
     * these calls answer with an empty payload, so the status is the whole result.
     */
    suspend fun subscribeChannel(channelId: String) =
        runCatching {
            ytMusic.subscribeChannel(channelId).status.value
        }

    suspend fun unsubscribeChannel(channelId: String) =
        runCatching {
            ytMusic.unsubscribeChannel(channelId).status.value
        }

    suspend fun addToLiked(mediaId: String) =
        runCatching {
            ytMusic.addToLiked(mediaId).status.value
        }

    suspend fun addToDisliked(mediaId: String) =
        runCatching {
            ytMusic.addToDisliked(mediaId).status.value
        }

    suspend fun removeFromLiked(mediaId: String) =
        runCatching {
            ytMusic.removeFromLiked(mediaId).status.value
        }

    suspend fun getSimpMusicChart() =
        runCatching {
            ytMusic.getSimpMusicChart().body<SimpMusicChartResponse>()
        }

    /**
     * Fetch the remote app config (TIDAL credentials) from GitHub raw.
     * Returns a [Result] so callers can fall back silently when the fetch/parse fails.
     */
    suspend fun getTidalRemoteConfig(dev: Boolean = false): Result<RemoteConfig> =
        runCatching {
            ytMusic.getTidalRemoteConfig(dev)
        }

    /**
     * Ensure a valid Tidal OAuth token is available, refreshing if expired.
     * In-memory only — token is re-fetched on each app launch (follows Spotify auth pattern).
     */
    private suspend fun ensureTidalToken(): String =
        tidalTokenMutex.withLock {
            val now = Clock.System.now().toEpochMilliseconds()
            val cached = tidalAccessToken
            if (cached != null && now < tidalTokenExpiresAt) return@withLock cached

            val response = ytMusic.getTidalOAuthToken().body<TidalOAuthResponse>()
            tidalAccessToken = response.accessToken
            tidalTokenExpiresAt = now + (response.expiresIn * 1000L) - 60_000L
            Logger.d("Stream", "Tidal OAuth token refreshed, expires in ${response.expiresIn}s")
            response.accessToken
        }

    /**
     * Search Tidal official API for metadata (bpm, key, keyScale).
     * Token is managed in-memory and auto-refreshed when expired.
     */
    suspend fun searchTidalMetadata(
        query: String,
        durationSeconds: Int,
    ) = runCatching {
        val token = ensureTidalToken()
        val searchRes = ytMusic.searchTidalId(token, query).body<TidalSearchResponse>()
        val matchedItem =
            searchRes.tracks
                ?.items
                ?.filterNotNull()
                ?.filter { it.duration?.let { dur -> abs(dur - durationSeconds) <= 1 } ?: false }
                ?.minByOrNull { abs((it.duration ?: 0) - durationSeconds) }
                ?: throw Exception("No matching track found")
        val attrs = matchedItem.audioAnalysisAttributes
        TidalMetadataResult(
            bpm = attrs?.bpm?.toDoubleOrNull()?.toInt(),
            musicKey = attrs?.key,
            keyScale = attrs?.keyScale,
        )
    }

    // Any format carrying a signatureCipher would do; medium Opus is the one YouTube returns for
    // every video, logged in or not, which is why the lookup pins that itag rather than scanning.
    /**
     * Which extractor and cipher decoder produced this video's URLs in THIS run of the app, or null
     * if it has not been extracted yet. Diagnostic only — see [com.maxrave.kotlinytmusicscraper.extractor.ExtractSource].
     */
    fun getExtractSource(videoId: String): String? = ExtractSource.of(videoId)

    private fun getNParam(listFormat: List<PlayerResponse.StreamingData.Format>): String? =
        listFormat
            .firstOrNull { it.itag == ITAG.AUDIO_OPUS_MEDIUM }
            ?.let { format ->
                val sc = format.signatureCipher ?: format.url ?: return null
                val params = parseQueryString(sc)
                val url =
                    params["url"]?.let { URLBuilder(it) }
                        ?: run {
                            Logger.e(TAG, "Could not parse cipher url")
                            return null
                        }
                url.parameters["n"]
            }

    fun download(
        track: SongItem,
        filePath: String,
        videoId: String,
        isVideo: Boolean = false,
    ): Flow<DownloadProgress> =
        channelFlow {
            // Video if videoId is not null
            trySend(DownloadProgress(0.01f))
            player(videoId = videoId)
                .onSuccess { playerResponse ->
                    // A live broadcast has no file to save: player() hands it back as an HLS
                    // playlist with every format emptied, which would otherwise surface as the
                    // misleading "Audio format url is null" below.
                    if (playerResponse.second.videoDetails?.isLive == true) {
                        trySend(DownloadProgress.failed("Live streams cannot be downloaded"))
                        return@channelFlow
                    }
                    val audioFormat =
                        listOf(
                            playerResponse.second.streamingData
                                ?.formats
                                ?.filter { it.isAudio && it.url != null }
                                ?.maxByOrNull { it.bitrate },
                            playerResponse.second.streamingData
                                ?.adaptiveFormats
                                ?.filter { it.isAudio && it.url != null }
                                ?.maxByOrNull { it.bitrate },
                        ).maxByOrNull { it?.bitrate ?: 0 }
                    val videoFormat =
                        listOf(
                            playerResponse.second.streamingData
                                ?.formats
                                ?.filter { !it.isAudio && it.url != null }
                                ?.maxByOrNull { it.bitrate },
                            playerResponse.second.streamingData
                                ?.adaptiveFormats
                                ?.filter { !it.isAudio && it.url != null }
                                ?.maxByOrNull { it.bitrate },
                        ).maxByOrNull { it?.bitrate ?: 0 }
                    Logger.d(TAG, "Audio Format $audioFormat")
                    Logger.d(TAG, "Video Format $videoFormat")
                    val audioUrl =
                        audioFormat?.url ?: run {
                            trySend(DownloadProgress.failed("Audio format url is null"))
                            return@channelFlow
                        }
                    if (isVideo) {
                        runCatching {
                            val videoUrl = videoFormat?.url ?: throw Exception("Video format url is null")
                            val downloadAudioJob = ytMusic.download(audioUrl, ("$filePath.webm"))
                            val downloadVideoJob = ytMusic.download(videoUrl, ("$filePath.mp4"))
                            combine(downloadVideoJob, downloadAudioJob) { videoProgress, audioProgress ->
                                Pair(videoProgress, audioProgress)
                            }.collectLatest { (videoProgress, audioProgress) ->
                                if (videoProgress.isFailedDownload() || audioProgress.isFailedDownload()) {
                                    throw Exception("Download failed")
                                }
                                if (!videoProgress.first || !audioProgress.first) {
                                    trySend(
                                        DownloadProgress(
                                            videoDownloadProgress = videoProgress.second,
                                            audioDownloadProgress = audioProgress.second,
                                            downloadSpeed = if (videoProgress.third != 0) videoProgress.third else audioProgress.third,
                                        ),
                                    )
                                } else {
                                    trySend(DownloadProgress.MERGING)
                                    trySend(
                                        ytMusic.mergeAudioVideoDownload(
                                            filePath,
                                        ),
                                    )
                                }
                            }
                        }.onSuccess {
                            Logger.d(TAG, "Download Video Success")
                        }.onFailure {
                            it.printStackTrace()
                            trySend(DownloadProgress.failed(it.message ?: "Download failed"))
                        }
                    } else {
                        // Song if url is not null
                        runCatching {
                            ytMusic
                                .download(audioUrl, ("$filePath.webm"))
                                .collect { downloadProgress ->
                                    if (!downloadProgress.first) {
                                        trySend(DownloadProgress(audioDownloadProgress = downloadProgress.second))
                                    } else if (downloadProgress.isFailedDownload()) {
                                        throw Exception("Download failed")
                                    } else {
                                        trySend(DownloadProgress(audioDownloadProgress = 1f, isDone = true))
                                    }
                                }
                        }.onSuccess {
                            Logger.d(TAG, "Download only Audio Success")
                            // Convert to mp3
                            trySend(
                                ytMusic.saveAudioWithThumbnail(
                                    filePath,
                                    track,
                                ),
                            )
                        }.onFailure { e ->
                            e.printStackTrace()
                            trySend(DownloadProgress.failed(e.message ?: "Download failed"))
                        }
                    }
                }.onFailure {
                    it.printStackTrace()
                    Logger.d(TAG, "Player Response is null")
                    trySend(DownloadProgress.failed(it.message ?: "Player response is null"))
                }
        }.flowOn(Dispatchers.IO)

    private fun Triple<Boolean, Float, Int>.isFailedDownload(): Boolean = first && second < 1f

    suspend fun is403Url(url: String) = ytMusic.is403Url(url)

    companion object {
        const val MAX_GET_QUEUE_SIZE = 1000

        // Visitor data is a base64 protobuf: bytes 0x0a 0x0b (field 1, length 11) then an 11-char
        // id. "Cg" is fixed; the third char encodes the top 2 bits of the id's first byte, so it is
        // "s" for a digit or "-" and "t" for a letter or "_" ("u"/"v" only for a non-ASCII byte).
        // Matching "Cgt" alone missed every id starting with a digit.
        private val VISITOR_DATA_REGEX = Regex("^Cg[stuv][A-Za-z0-9_-]{15,}")

        const val DEFAULT_VISITOR_DATA = "CgtsZG1ySnZiQWtSbyiMjuGSBg%3D%3D"

    }
}