package com.maxrave.ktorext.network

import io.ktor.client.engine.HttpClientEngineConfig
import io.ktor.client.engine.HttpClientEngineFactory
import io.ktor.client.engine.okhttp.OkHttp

// OkHttp reads AppNetwork.current for every new connection; the ones already open are closed, or
// OkHttp would reuse them under the old settings (see AppConnections).
internal actual fun onNetworkSettingsChanged(settings: NetworkSettings) = AppConnections.evictAll()

internal actual fun plainEngine(): HttpClientEngineFactory<HttpClientEngineConfig> = OkHttp
