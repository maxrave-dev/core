package com.maxrave.data.di

import com.maxrave.common.AppIdentity
import com.maxrave.common.Config
import com.maxrave.data.connect.ConnectRepositoryImpl
import com.maxrave.domain.repository.ConnectRepository
import kotlinx.coroutines.CoroutineScope
import org.koin.core.qualifier.named
import org.koin.dsl.module
import org.simpmusic.loginsync.connect.ConnectRelayClient

/**
 * SimpMusic Connect lives as long as the app: other devices must be able to see and drive this one
 * whichever screen is open. The repository starts itself when first injected (App does so at launch).
 */
val connectModule =
    module {
        single { ConnectRelayClient(userAgent = get<AppIdentity>().userAgent) }
        single<ConnectRepository> {
            ConnectRepositoryImpl(
                dataStore = get(),
                handler = get(),
                client = get(),
                scope = get<CoroutineScope>(named(Config.SERVICE_SCOPE)),
            )
        }
    }
