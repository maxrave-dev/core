package com.maxrave.data.di.loader

import com.maxrave.common.Config.SERVICE_SCOPE
import com.maxrave.data.player.AvPlayerAdapter
import com.maxrave.data.player.IosAudioCache
import com.maxrave.domain.manager.DataStoreManager
import kotlinx.coroutines.flow.first
import com.maxrave.data.player.IosDownloads
import com.maxrave.domain.mediaservice.handler.DownloadHandler
import com.maxrave.domain.mediaservice.player.MediaPlayerInterface
import com.maxrave.domain.repository.CacheRepository
import com.maxrave.data.librarysync.LibrarySyncPhoneRepositoryImpl
import com.maxrave.data.librarysync.SyncApplier
import com.maxrave.data.librarysync.SyncEngine
import com.maxrave.data.librarysync.SyncedSettings
import com.maxrave.data.loginsync.LoginSyncSenderRepositoryImpl
import com.maxrave.data.loginsync.LoginSyncStore
import com.maxrave.domain.repository.LibrarySyncPhoneRepository
import com.maxrave.domain.repository.LibrarySyncRepository
import com.maxrave.domain.repository.LoginSyncSenderRepository
import org.simpmusic.loginsync.LoginSyncClient
import org.simpmusic.loginsync.PairedSyncClient
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.koin.core.context.loadKoinModules
import org.koin.core.qualifier.named
import org.koin.dsl.module

actual fun loadMediaService() {
    loadKoinModules(module {
        single<CoroutineScope>(named(SERVICE_SCOPE)) {
            CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        }
        single { IosAudioCache { get<DataStoreManager>().maxSongCacheSize.first().toLong() } }
        single { AvPlayerAdapter(get(), get(), get()) }
        single<MediaPlayerInterface> { get<AvPlayerAdapter>() }
        single { IosDownloads(get(), get(), get(), get()) }
        single<DownloadHandler> { get<IosDownloads>() }
        single<CacheRepository> { get<IosDownloads>() }
    })
}

actual fun loadLoginSyncModule() {
    loadKoinModules(
        module {
            // The iPhone sends sign-ins to the Desktop and drives library sync rounds, as Android does.
            single { LoginSyncStore(get(), get(), get()) }
            single<LoginSyncSenderRepository> { LoginSyncSenderRepositoryImpl(get(), LoginSyncClient()) }
            single { SyncedSettings(get(), get()) }
            single { SyncEngine(get(), get(), SyncApplier(get(), get()), get()) }
            single<LibrarySyncPhoneRepository> {
                LibrarySyncPhoneRepositoryImpl(get(), get(), get(), get(), get(), get(), PairedSyncClient())
            }
            single<LibrarySyncRepository> { get<LibrarySyncPhoneRepository>() }
        },
    )
}
