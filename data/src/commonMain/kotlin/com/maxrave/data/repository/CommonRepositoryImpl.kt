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

import com.maxrave.data.db.MusicDatabase
import com.maxrave.data.db.datasource.LocalDataSource
import com.maxrave.data.io.fileDir
import com.maxrave.data.io.fileSystem
import com.maxrave.domain.data.entities.NotificationEntity
import com.maxrave.domain.data.model.cookie.CookieItem
import com.maxrave.domain.data.model.library.LibraryCollectionPreview
import com.maxrave.domain.data.model.library.LibraryOverview
import com.maxrave.domain.data.model.promo.Promo
import com.maxrave.domain.data.type.RecentlyType
import com.maxrave.domain.manager.DataStoreManager
import com.maxrave.domain.manager.NetworkPrefs
import com.maxrave.domain.repository.CommonRepository
import com.maxrave.ktorext.network.AppNetwork
import com.maxrave.ktorext.network.AppProxy
import com.maxrave.ktorext.network.DohProvider
import com.maxrave.ktorext.network.NetworkSettings
import com.maxrave.ktorext.network.ProxyKind
import com.maxrave.kotlinytmusicscraper.YouTube
import com.maxrave.kotlinytmusicscraper.models.YouTubeLocale
import com.maxrave.logger.Logger
import com.maxrave.spotify.Spotify
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okio.IOException
import okio.Path.Companion.toPath
import okio.buffer
import okio.use
import org.simpmusic.aiservice.AIHost
import org.simpmusic.aiservice.AiClient
import kotlin.time.Clock
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.ExperimentalTime

internal class CommonRepositoryImpl(
    private val coroutineScope: CoroutineScope,
    private val database: MusicDatabase,
    private val localDataSource: LocalDataSource,
    private val youTube: YouTube,
    private val spotify: Spotify,
    private val aiClient: AiClient,
) : CommonRepository {
    @OptIn(ExperimentalTime::class)
    override suspend fun getAiModels(): Result<List<String>> = aiClient.listModels()

    override fun init(
        dataStoreManager: DataStoreManager,
        isDevBuild: Boolean,
    ) {
        // Older versions left the sign-in cookies in this file, for yt-dlp. Nothing reads it any more.
        coroutineScope.launch(Dispatchers.IO) {
            runCatching { fileSystem().delete("${fileDir()}/ytdlp-cookie.txt".toPath()) }
        }
        // Every connection the app opens reads its proxy, Secure DNS and "Downloaded music only"
        // from AppNetwork, so the saved settings go there the moment they change. Never on this scope's
        // own thread: on Desktop that is the player's, which waits for these settings before it opens
        // a track (StreamRelay.wrap), and so held both up for the full three seconds.
        coroutineScope.launch(Dispatchers.Default) {
            combine(
                combine(
                    dataStoreManager.usingProxy,
                    dataStoreManager.proxyType,
                    dataStoreManager.proxyHost,
                    dataStoreManager.proxyPort,
                ) { usingProxy, proxyType, proxyHost, proxyPort ->
                    ProxyData(proxyType, proxyHost, proxyPort, "", "").takeIf { usingProxy == DataStoreManager.TRUE }
                },
                dataStoreManager.proxyUsername,
                dataStoreManager.proxyPassword,
                dataStoreManager.getString(NetworkPrefs.DOH_PROVIDER),
                dataStoreManager.getString(NetworkPrefs.DOH_CUSTOM_URL),
            ) { proxy, username, password, dohProvider, dohCustomUrl ->
                NetworkSettings(
                    proxy =
                        proxy?.takeIf { it.host.isNotBlank() && it.port in 1..65535 }?.let {
                            AppProxy(
                                kind = if (it.type == DataStoreManager.ProxyType.PROXY_TYPE_HTTP) ProxyKind.HTTP else ProxyKind.SOCKS,
                                host = it.host.trim(),
                                port = it.port,
                                username = username,
                                password = password,
                            )
                        },
                    doh = DohProvider.fromId(dohProvider),
                    dohCustomUrl = dohCustomUrl.orEmpty(),
                )
            }.combine(dataStoreManager.getString(NetworkPrefs.OFFLINE_ONLY)) { settings, offlineOnly ->
                settings.copy(offlineOnly = offlineOnly == DataStoreManager.TRUE)
            }.distinctUntilChanged()
                .collectLatest { settings ->
                    AppNetwork.update(settings)
                    Logger.i(
                        "Network",
                        "proxy=${settings.proxy?.kind ?: "off"}, secureDns=${settings.doh?.id ?: "off"}, offlineOnly=${settings.offlineOnly}",
                    )
                }
        }
        coroutineScope.launch {
            val resetSpotifyToken =
                launch {
                    dataStoreManager.setSpotifyClientToken("")
                    dataStoreManager.setSpotifyPersonalToken("")
                    dataStoreManager.setSpotifyClientTokenExpires(Clock.System.now().epochSeconds)
                    dataStoreManager.setSpotifyPersonalTokenExpires(Clock.System.now().epochSeconds)
                }
            val localeJob =
                launch {
                    combine(dataStoreManager.location, dataStoreManager.language) { location, language ->
                        Pair(location, language)
                    }.collectLatest { (location, language) ->
                        youTube.locale =
                            YouTubeLocale(
                                location,
                                try {
                                    language.substring(0..1)
                                } catch (e: Exception) {
                                    "en"
                                },
                            )
                    }
                }
            val ytCookieJob =
                launch {
                    dataStoreManager.cookie.distinctUntilChanged().collectLatest { cookie ->
                        if (cookie.isNotEmpty()) {
                            youTube.cookie = cookie
                            youTube.visitorData()?.let {
                                youTube.visitorData = it
                            }
                        } else {
                            youTube.cookie = null
                        }
                        Logger.d("YouTube", "New cookie")
                    }
                }
            val pageIdJob =
                launch {
                    dataStoreManager.pageId.distinctUntilChanged().collectLatest { pageId ->
                        youTube.pageId = pageId.ifEmpty { null }
                        Logger.d("YouTube", "New pageId")
                    }
                }
            val authUserJob =
                launch {
                    dataStoreManager.authUser.distinctUntilChanged().collectLatest { authUser ->
                        youTube.authUser = authUser
                        Logger.d("YouTube", "New authUser")
                    }
                }
            val usingProxy =
                launch {
                    combine(
                        combine(
                            dataStoreManager.usingProxy,
                            dataStoreManager.proxyType,
                            dataStoreManager.proxyHost,
                            dataStoreManager.proxyPort,
                        ) { usingProxy, proxyType, proxyHost, proxyPort ->
                            (usingProxy == DataStoreManager.TRUE) to ProxyData(proxyType, proxyHost, proxyPort, "", "")
                        },
                        dataStoreManager.proxyUsername,
                        dataStoreManager.proxyPassword,
                    ) { (enabled, baseData), username, password ->
                        enabled to baseData.copy(username = username, password = password)
                    }.distinctUntilChanged().collectLatest { (usingProxy, data) ->
                        if (usingProxy) {
                            withContext(Dispatchers.IO) {
                                // Set SOCKS proxy authenticator if credentials are provided
                                if (data.type == DataStoreManager.ProxyType.PROXY_TYPE_SOCKS &&
                                    data.username.isNotEmpty() && data.password.isNotEmpty()
                                ) {
                                    setProxyAuthenticator(data.username, data.password)
                                } else {
                                    clearProxyAuthenticator()
                                }
                            }
                        } else {
                            clearProxyAuthenticator()
                        }
                        // The proxy itself is not set on the YouTube and Spotify clients any more: their
                        // engine (getEngine) takes it from AppNetwork per connection, and a fixed engine
                        // proxy would win over that and lag behind it.
                    }
                }
            val dataSyncIdJob =
                launch {
                    dataStoreManager.dataSyncId.collectLatest { dataSyncId ->
                        youTube.dataSyncId = dataSyncId
                    }
                }
            val visitorDataJob =
                launch {
                    dataStoreManager.visitorData.collectLatest { visitorData ->
                        youTube.visitorData = visitorData
                    }
                }
            // Observe job: push cached TIDAL credentials from DataStore into YouTube.
            // Only override when non-blank — credentials are not hard-coded, so an empty cache
            // just leaves TIDAL disabled until the remote config is fetched.
            val tidalCredentialJob =
                launch {
                    combine(
                        dataStoreManager.tidalClientId,
                        dataStoreManager.tidalClientSecret,
                    ) { id, secret -> id to secret }
                        .distinctUntilChanged()
                        .collectLatest { (id, secret) ->
                            if (id.isNotBlank()) youTube.tidalClientId = id
                            if (secret.isNotBlank()) youTube.tidalClientSecret = secret
                        }
                }
            // Fetch job: pull the latest TIDAL credentials from GitHub raw on each launch
            // (async, non-blocking). On success we persist into DataStore; the observe job
            // above then propagates the new values into YouTube reactively.
            val tidalRemoteConfigJob =
                launch {
                    // One that fails is tried again: a process begun without network would go without the promos
                    // block, and What's new waits for it.
                    var pause = CONFIG_RETRY_FIRST
                    do {
                        val fetched =
                            youTube
                                .getTidalRemoteConfig(dev = isDevBuild)
                                .onSuccess { config ->
                                    // Persist only non-blank fields so a malformed/partial file never
                                    // wipes a previously cached value. No need to diff against the current
                                    // value — the observe job's distinctUntilChanged already prevents
                                    // redundant pushes into YouTube.
                                    config.tidalClientId
                                        ?.takeIf { it.isNotBlank() }
                                        ?.let { dataStoreManager.setTidalClientId(it) }
                                    config.tidalClientSecret
                                        ?.takeIf { it.isNotBlank() }
                                        ?.let { dataStoreManager.setTidalClientSecret(it) }
                                    // Home decides the banner from whatever block is saved when its turn
                                    // comes: a fetch that lands first serves this launch, a slower one the
                                    // next. No block means no campaign, so "[]" clears it; an unchanged block
                                    // costs nothing, DataStore skips equal writes.
                                    dataStoreManager.putString(
                                        Promo.cacheKey(isDevBuild),
                                        config.promos?.toString() ?: "[]",
                                    )
                                }.onFailure {
                                    Logger.e("RemoteConfig", "TIDAL remote config fetch failed: ${it.message}")
                                }
                        if (fetched.isFailure) {
                            delay(pause)
                            pause = minOf(pause * 2, CONFIG_RETRY_MOST)
                        }
                    } while (fetched.isFailure)
                }
            val aiClientProviderJob =
                launch {
                    dataStoreManager.aiProvider.collectLatest { provider ->
                        aiClient.host = AIHost.fromSetting(provider)
                    }
                }
            val aiClientApiKeyJob =
                launch {
                    dataStoreManager.aiApiKey.collectLatest { apiKey ->
                        aiClient.apiKey =
                            apiKey.ifEmpty {
                                null
                            }
                    }
                }
            val aiCustomModelIdJob =
                launch {
                    dataStoreManager.customModelId.collectLatest { modelId ->
                        aiClient.customModelId =
                            modelId.ifEmpty {
                                null
                            }
                    }
                }
            val aiCustomBaseUrlJob =
                launch {
                    dataStoreManager.customOpenAIBaseUrl.collectLatest { baseUrl ->
                        aiClient.customBaseUrl =
                            baseUrl.ifEmpty {
                                null
                            }
                    }
                }
            val aiCustomHeadersJob =
                launch {
                    dataStoreManager.customOpenAIHeaders.collectLatest { headers ->
                        aiClient.customHeaders =
                            if (headers.isNotEmpty()) {
                                try {
                                    // Parse JSON format: {"key1":"value1","key2":"value2"}
                                    headers
                                        .trim()
                                        .removeSurrounding("{", "}")
                                        .split(",")
                                        .mapNotNull { pair ->
                                            val parts = pair.split(":")
                                            if (parts.size == 2) {
                                                parts[0].trim().removeSurrounding("\"") to
                                                    parts[1].trim().removeSurrounding("\"")
                                            } else {
                                                null
                                            }
                                        }.toMap()
                                } catch (e: Exception) {
                                    Logger.e("CommonRepository", "Failed to parse custom headers: ${e.message}")
                                    null
                                }
                            } else {
                                null
                            }
                    }
                }

            localeJob.join()
            ytCookieJob.join()
            pageIdJob.join()
            authUserJob.join()
            usingProxy.join()
            dataSyncIdJob.join()
            visitorDataJob.join()
            resetSpotifyToken.join()
            aiClientProviderJob.join()
            aiClientApiKeyJob.join()
            aiCustomModelIdJob.join()
            aiCustomBaseUrlJob.join()
            aiCustomHeadersJob.join()
        }
    }

    // Database
    override fun closeDatabase() {
        database.close()
    }

    override fun getDatabasePath() =
        com.maxrave.data.db
            .getDatabasePath()

    override suspend fun databaseDaoCheckpoint() = localDataSource.checkpoint()

    // Recently data
    override fun getAllRecentData(): Flow<List<RecentlyType>> =
        flow {
            emit(localDataSource.getAllRecentData())
        }.flowOn(Dispatchers.IO)

    override fun getLibraryOverview(): Flow<LibraryOverview> =
        combine(
            collectionPreview(localDataSource.countLikedSongs(), localDataSource.getLikedSongThumbnails(LIBRARY_ARTWORK)),
            collectionPreview(localDataSource.countFollowedArtists(), localDataSource.getFollowedArtistThumbnails(LIBRARY_ARTWORK)),
            // Already capped at 50 by its own query, so the list size is the count the card shows.
            localDataSource.getMostPlayedSongs().map { songs ->
                LibraryCollectionPreview(songs.size, songs.mapNotNull { it.thumbnails }.take(LIBRARY_ARTWORK))
            },
            collectionPreview(localDataSource.countDownloadedSongs(), localDataSource.getDownloadedSongThumbnails(LIBRARY_ARTWORK)),
        ) { favorite, followed, mostPlayed, downloaded ->
            LibraryOverview(favorite, followed, mostPlayed, downloaded)
        }.distinctUntilChanged()
            .flowOn(Dispatchers.IO)

    private fun collectionPreview(
        count: Flow<Int>,
        thumbnails: Flow<List<String?>>,
    ): Flow<LibraryCollectionPreview> = combine(count, thumbnails) { n, urls -> LibraryCollectionPreview(n, urls.filterNotNull()) }

    // Notifications
    override suspend fun insertNotification(notificationEntity: NotificationEntity) =
        withContext(Dispatchers.IO) {
            localDataSource.insertNotification(notificationEntity)
        }

    override suspend fun getAllNotifications(): Flow<List<NotificationEntity>?> =
        flow {
            emit(localDataSource.getAllNotification())
        }.flowOn(Dispatchers.IO)

    override suspend fun isNotificationExists(link: String): Boolean =
        withContext(Dispatchers.IO) {
            localDataSource.countNotificationByLink(link) > 0
        }

    override suspend fun deleteNotification(id: Long) =
        withContext(Dispatchers.IO) {
            localDataSource.deleteNotification(id)
        }

    override suspend fun writeTextToFile(
        text: String,
        filePath: String,
    ): Boolean {
        try {
            fileSystem().sink(filePath.toPath()).buffer().use { sink ->
                sink.writeUtf8(text)
                sink.close()
                return true
            }
        } catch (e: IOException) {
            e.printStackTrace()
            return false
        }
    }

    /**
     * Original from YTDLnis app
     */
    override suspend fun getCookiesFromInternalDatabase(
        url: String,
        packageName: String,
    ): CookieItem =
        withContext(Dispatchers.IO) {
            return@withContext getCookies(
                url,
                packageName,
            )
        }
}

private data class ProxyData(
    val type: DataStoreManager.ProxyType,
    val host: String,
    val port: Int,
    val username: String,
    val password: String,
)

expect fun setProxyAuthenticator(username: String, password: String)

expect fun clearProxyAuthenticator()

/** Newest artwork per Your library card; the card draws as many of these as its fan has slots. */
private const val LIBRARY_ARTWORK = 3

private val CONFIG_RETRY_FIRST = 30.seconds
private val CONFIG_RETRY_MOST = 15.minutes

expect fun getCookies(
    url: String,
    packageName: String,
): CookieItem