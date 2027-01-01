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

package com.maxrave.data.di.loader

import com.maxrave.common.AppIdentity
import com.maxrave.media3.di.loadMediaService
import com.maxrave.data.librarysync.LibrarySyncPhoneRepositoryImpl
import com.maxrave.data.librarysync.SyncApplier
import com.maxrave.data.librarysync.SyncArtwork
import com.maxrave.data.librarysync.SyncEngine
import com.maxrave.data.librarysync.SyncedSettings
import com.maxrave.data.loginsync.LoginSyncSenderRepositoryImpl
import com.maxrave.data.loginsync.LoginSyncStore
import com.maxrave.data.watch.WatchLibraryRepositoryImpl
import com.maxrave.data.watch.WatchRepositoryImpl
import com.maxrave.domain.manager.WatchInbox
import com.maxrave.domain.repository.LibrarySyncPhoneRepository
import com.maxrave.domain.repository.LibrarySyncRepository
import com.maxrave.domain.repository.LoginSyncSenderRepository
import com.maxrave.domain.repository.WatchLibraryRepository
import org.koin.core.context.loadKoinModules
import org.simpmusic.loginsync.LoginSyncClient
import org.simpmusic.loginsync.PairedSyncClient
import org.koin.dsl.bind
import org.koin.dsl.module

actual fun loadMediaService() {
    loadMediaService()
}

actual fun loadLoginSyncModule() {
    loadKoinModules(
        module {
            single { LoginSyncStore(get(), get()) }
            single<LoginSyncSenderRepository> { LoginSyncSenderRepositoryImpl(get(), LoginSyncClient()) }
            // Library sync (#2663): this phone drives every round with the computer it is paired with.
            single { SyncedSettings(get(), get()) }
            single { SyncEngine(get(), get(), SyncApplier(get(), get()), get(), SyncArtwork(get(), get())) }
            single<LibrarySyncPhoneRepository> {
                LibrarySyncPhoneRepositoryImpl(get(), get(), get(), get(), get(), get(), get(), PairedSyncClient())
            }
            single<LibrarySyncRepository> { get<LibrarySyncPhoneRepository>() }
            // The Wear OS app's own side; the phone's is in repositoryModule.
            single {
                WatchLibraryRepositoryImpl(
                    getOrNull(), get(), get(), get(), get(), get(), get(), get(), get(),
                    get<AppIdentity>().versionName,
                )
            } bind WatchLibraryRepository::class
            single<WatchInbox> {
                if (get<AppIdentity>().isWatch) get<WatchLibraryRepositoryImpl>() else get<WatchRepositoryImpl>()
            }
        },
    )
}
