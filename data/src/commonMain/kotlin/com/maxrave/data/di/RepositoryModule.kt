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

package com.maxrave.data.di

import com.maxrave.data.mediaservice.LanCastManager
import com.maxrave.data.search.SongFinder
import com.maxrave.domain.mediaservice.player.OutputSwitcher
import com.maxrave.common.AppIdentity
import com.maxrave.common.Config.SERVICE_SCOPE
import com.maxrave.data.io.fileDir
import com.maxrave.data.agent.AgentChatImpl
import com.maxrave.data.agent.AgentSources
import com.maxrave.data.agent.AgentSuggesterImpl
import com.maxrave.data.aitools.AiPreviewsImpl
import com.maxrave.data.aitools.AiToolsRepositoryImpl
import com.maxrave.data.library.LibraryEdits
import com.maxrave.data.lyrics.SourceLyrics
import com.maxrave.data.mediaservice.OutputChoice
import com.maxrave.data.mediaservice.QueueStarter
import com.maxrave.data.repository.AccountRepositoryImpl
import com.maxrave.data.repository.AlbumRepositoryImpl
import com.maxrave.data.repository.AnalyticsRepositoryImpl
import com.maxrave.data.repository.ArtistRepositoryImpl
import com.maxrave.data.repository.ArtworkRepositoryImpl
import com.maxrave.data.repository.AutoEqRepositoryImpl
import com.maxrave.data.repository.BlockedContentRepositoryImpl
import com.maxrave.data.lyrics.LyricsRomanizerRepositoryImpl
import com.maxrave.data.repository.CommonRepositoryImpl
import com.maxrave.data.repository.DiscordRepositoryImpl
import com.maxrave.data.repository.EqualizerRepositoryImpl
import com.maxrave.data.repository.HomeRepositoryImpl
import com.maxrave.data.repository.ImportRepositoryImpl
import com.maxrave.data.repository.LocalPlaylistRepositoryImpl
import com.maxrave.data.repository.LyricsCanvasRepositoryImpl
import com.maxrave.data.repository.PlaybackPositionRepositoryImpl
import com.maxrave.data.repository.PlaylistRepositoryImpl
import com.maxrave.data.repository.PodcastRepositoryImpl
import com.maxrave.data.repository.CarRepositoryImpl
import com.maxrave.data.repository.AgentMemoryRepositoryImpl
import com.maxrave.data.repository.RecognitionHistoryRepositoryImpl
import com.maxrave.data.repository.SearchRepositoryImpl
import com.maxrave.data.repository.SongRepositoryImpl
import com.maxrave.data.repository.SpeedDialRepositoryImpl
import com.maxrave.data.repository.StreamRepositoryImpl
import com.maxrave.data.repository.TasteRepositoryImpl
import com.maxrave.data.repository.UpdateRepositoryImpl
import com.maxrave.data.repository.UsageStatisticsRepositoryImpl
import com.maxrave.data.watch.WatchRepositoryImpl
import com.maxrave.data.loginsync.LoginSyncStore
import com.maxrave.data.dataStore.createLocalDataStore
import com.maxrave.domain.repository.AccountRepository
import com.maxrave.domain.manager.AgentChat
import com.maxrave.domain.manager.AgentSuggester
import com.maxrave.domain.manager.AiPreviews
import com.maxrave.domain.manager.DataStoreManager
import com.maxrave.domain.repository.AgentMemoryRepository
import com.maxrave.domain.repository.AiToolsRepository
import com.maxrave.domain.repository.AlbumRepository
import com.maxrave.domain.repository.AnalyticsRepository
import com.maxrave.domain.repository.ArtistRepository
import com.maxrave.domain.repository.ArtworkRepository
import com.maxrave.domain.repository.AutoEqRepository
import com.maxrave.domain.repository.BlockedContentRepository
import com.maxrave.domain.repository.LyricsRomanizerRepository
import com.maxrave.domain.repository.CommonRepository
import com.maxrave.domain.repository.DiscordRepository
import com.maxrave.domain.repository.EqualizerRepository
import com.maxrave.domain.repository.HomeRepository
import com.maxrave.domain.repository.ImportRepository
import com.maxrave.domain.repository.LocalPlaylistRepository
import com.maxrave.domain.repository.LyricsCanvasRepository
import com.maxrave.domain.repository.PlaybackPositionRepository
import com.maxrave.domain.repository.PlaylistRepository
import com.maxrave.domain.repository.PodcastRepository
import com.maxrave.domain.repository.CarRepository
import com.maxrave.domain.repository.RecognitionHistoryRepository
import com.maxrave.domain.repository.SearchRepository
import com.maxrave.domain.repository.SongRepository
import com.maxrave.domain.repository.SpeedDialRepository
import com.maxrave.domain.repository.StreamRepository
import com.maxrave.domain.repository.TasteRepository
import com.maxrave.domain.repository.UpdateRepository
import com.maxrave.domain.repository.UsageStatisticsRepository
import com.maxrave.domain.repository.WatchRepository
import kotlinx.coroutines.flow.combine
import org.koin.core.qualifier.named
import org.koin.dsl.bind
import org.koin.dsl.module
import org.simpmusic.aiservice.AiClient
import org.simpmusic.aiservice.Lookup

val repositoryModule =
    module {
        single<AccountRepository>(createdAtStart = true) {
            AccountRepositoryImpl(get(), get())
        }

        single<AlbumRepository>(createdAtStart = true) {
            AlbumRepositoryImpl(get(), get())
        }

        single<ArtworkRepository>(createdAtStart = true) {
            ArtworkRepositoryImpl(get())
        }

        single<ArtistRepository>(createdAtStart = true) {
            ArtistRepositoryImpl(get(), get(), get())
        }

        single<CommonRepository>(createdAtStart = true) {
            CommonRepositoryImpl(get(named(SERVICE_SCOPE)), get(), get(), get(), get(), get()).apply {
                this.init(get(), get<AppIdentity>().isDevBuild)
            }
        }

        // At start: a Full build drops the token kizzy's login left behind as soon as it launches.
        single<DiscordRepository>(createdAtStart = true) {
            DiscordRepositoryImpl(get())
        }

        // Lazy for the same reason its client is: the picker is the only thing that wants it.
        single<AutoEqRepository> {
            AutoEqRepositoryImpl(get(), get())
        }

        // Lazy: constructing it costs a few File.length() calls (plus, while the pack is missing,
        // one background read of the stored selection), but the kuromoji dictionary behind it is
        // loaded on first Japanese line, or right after a download installs it, and never at
        // startup — so this must NOT be createdAtStart, or every launch pays for a feature most
        // listeners leave off. The path is where Android keeps the downloaded ipadic pack (the
        // APK no longer bundles it); Desktop and iOS ignore it.
        single<LyricsRomanizerRepository> {
            LyricsRomanizerRepositoryImpl("${fileDir()}/kuromoji-ipadic", get())
        }

        single<HomeRepository>(createdAtStart = true) {
            HomeRepositoryImpl(get(), get(), get())
        }

        single<SongFinder> {
            SongFinder(youTube = get())
        }

        single<ImportRepository>(createdAtStart = true) {
            ImportRepositoryImpl(get(), get())
        }

        single<LocalPlaylistRepository>(createdAtStart = true) {
            LocalPlaylistRepositoryImpl(get(), get(), get())
        }

        single<LyricsCanvasRepository>(createdAtStart = true) {
            LyricsCanvasRepositoryImpl(get(), get(), get(), get(), get())
        }

        single<PlaylistRepository>(createdAtStart = true) {
            PlaylistRepositoryImpl(get(), get(), get(), get(), get())
        }

        single<PodcastRepository>(createdAtStart = true) {
            PodcastRepositoryImpl(get(), get())
        }

        single<SearchRepository>(createdAtStart = true) {
            SearchRepositoryImpl(get(), get())
        }

        single<SongRepository>(createdAtStart = true) {
            SongRepositoryImpl(get(), get(), get(), get(), get(), get(), get())
        }

        single<OutputSwitcher> { LanCastManager(get(), get(), get()) }
        single<OutputChoice> { OutputChoice(get(), get()) }
        single<StreamRepository>(createdAtStart = true) {
            StreamRepositoryImpl(get(), get(), aacOnly = get<AppIdentity>().isWatch)
        }

        single<UpdateRepository>(createdAtStart = true) {
            UpdateRepositoryImpl(get())
        }

        single<AnalyticsRepository>(createdAtStart = true) {
            AnalyticsRepositoryImpl(get(), get())
        }

        // Lazy: only the taste card in Library asks for it.
        single<TasteRepository> {
            TasteRepositoryImpl(get(), get())
        }

        single<QueueStarter> {
            QueueStarter(get(), get(), get(), get())
        }

        single<LibraryEdits> {
            LibraryEdits(get(), get(), get())
        }

        single<SourceLyrics> {
            SourceLyrics(get(), get())
        }

        single<AiPreviewsImpl> {
            AiPreviewsImpl()
        } bind AiPreviews::class

        single<AiToolsRepository> {
            AiToolsRepositoryImpl(
                createLocalDataStore("ai_tools"),
                get<AiPreviewsImpl>(),
                get(), get(), get(), get(), get(), get(), get(), get(), get(), get(), get(), get(),
                get(), get(), get(), get(), get(), get(), get(), get(), get(), get(), get(),
            )
        }

        single<AgentChat> {
            val client = get<AiClient>()
            val lookup = get<Lookup>()
            val settings = get<DataStoreManager>()
            AgentChatImpl(
                get(named(SERVICE_SCOPE)),
                client::chat,
                // Two servers of the user's own are as different as two providers.
                combine(settings.aiProvider, settings.customOpenAIBaseUrl) { provider, server -> "$provider $server" },
                get(),
                get(),
                get(),
                get(),
                get(),
                AgentSources(lookup::docs, lookup::web, settings.exaApiKey),
                settings.agentInstructions,
            )
        }

        single<AgentSuggester> {
            AgentSuggesterImpl(get(named(SERVICE_SCOPE)), get())
        }

        single<UsageStatisticsRepository> {
            UsageStatisticsRepositoryImpl(createLocalDataStore("usage_statistics"))
        }

        single<BlockedContentRepository> {
            BlockedContentRepositoryImpl(get())
        }

        single<PlaybackPositionRepository> {
            PlaybackPositionRepositoryImpl(get())
        }

        single<EqualizerRepository> {
            EqualizerRepositoryImpl(get(), get(), get())
        }

        single<CarRepository> {
            CarRepositoryImpl(get())
        }

        single<SpeedDialRepository> {
            SpeedDialRepositoryImpl(get())
        }

        // WatchTransport comes from :watchLink, which only the Full Android build carries. Without it the
        // repository says it is not available, and nothing about a watch shows.
        single {
            WatchRepositoryImpl(
                getOrNull(), get(), get(), get(), LoginSyncStore(get(), get()), get(), get(), get(), get(),
                get<AppIdentity>().versionName,
            )
        } bind WatchRepository::class

        single<RecognitionHistoryRepository> {
            RecognitionHistoryRepositoryImpl(get())
        }
        single<AgentMemoryRepository> {
            AgentMemoryRepositoryImpl(get())
        }
    }
