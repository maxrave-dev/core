package com.maxrave.ktorext.network

import io.ktor.client.HttpClient
import io.ktor.client.engine.HttpClientEngine
import io.ktor.client.request.HttpSendPipeline
import io.ktor.utils.io.InternalAPI

/**
 * Every Ktor client the app builds through `getEngine()` gets this engine: the platform engine
 * unchanged, plus one check before each request is sent. While "Downloaded music only" is on, a
 * request to anything but the local network fails with [OfflineOnlyException] before a socket is
 * opened, exactly as if the device had no connection.
 *
 * The platform engine keeps doing all the work: [install] installs it first, so its own send
 * interceptor is the one that executes the request.
 */
@OptIn(InternalAPI::class)
internal class AppEngine(
    private val delegate: HttpClientEngine,
) : HttpClientEngine by delegate {
    @OptIn(InternalAPI::class)
    override fun install(client: HttpClient) {
        delegate.install(client)
        client.sendPipeline.intercept(HttpSendPipeline.Before) {
            AppNetwork.awaitLoaded()
            val host = context.url.host
            if (AppNetwork.current.offlineOnly && !isLocalHost(host)) throw OfflineOnlyException(host)
        }
    }
}
