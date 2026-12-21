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
