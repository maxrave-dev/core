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

@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class, kotlinx.cinterop.UnsafeNumber::class)

package com.maxrave.ktorext

import com.maxrave.ktorext.network.AppEngine
import com.maxrave.ktorext.network.AppNetwork
import com.maxrave.ktorext.network.AppProxy
import com.maxrave.ktorext.network.ProxyKind
import com.maxrave.ktorext.network.answerProxyChallenge
import com.maxrave.ktorext.network.applyAppProxy
import com.maxrave.ktorext.network.isLocalHost
import com.maxrave.ktorext.network.supportsAppProxy
import io.ktor.client.engine.HttpClientEngine
import io.ktor.client.engine.HttpClientEngineBase
import io.ktor.client.engine.HttpClientEngineCapability
import io.ktor.client.engine.HttpClientEngineConfig
import io.ktor.client.engine.HttpClientEngineFactory
import io.ktor.client.engine.darwin.Darwin
import io.ktor.client.request.HttpRequestData
import io.ktor.client.request.HttpResponseData
import io.ktor.utils.io.InternalAPI
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import platform.Foundation.NSURLSessionAuthChallengePerformDefaultHandling
import kotlin.concurrent.AtomicReference
import kotlin.time.Duration.Companion.minutes

/**
 * Darwin with the app's network settings. Secure DNS is process-wide on iOS (the default privacy
 * context), so only the proxy is handled here, and it follows Settings without a restart: see
 * [ProxyFollowingDarwin].
 */
actual fun getEngine(): HttpClientEngineFactory<HttpClientEngineConfig> = AppDarwin

private object AppDarwin : HttpClientEngineFactory<HttpClientEngineConfig> {
    override fun create(block: HttpClientEngineConfig.() -> Unit): HttpClientEngine = AppEngine(ProxyFollowingDarwin(block))
}

/**
 * A URL session takes its proxy once, when it is created, and a Darwin engine keeps one session for
 * its whole life. This engine therefore holds a Darwin engine made for the proxy saved in Settings
 * and sends each request through it; when the saved proxy has changed, it makes a new one first. The
 * one it replaces is closed a minute later, which lets the requests already on it finish (Darwin
 * closes with `finishTasksAndInvalidate`).
 */
@OptIn(InternalAPI::class)
private class ProxyFollowingDarwin(
    private val block: HttpClientEngineConfig.() -> Unit,
) : HttpClientEngineBase("ktor-darwin-app") {
    private val current = AtomicReference(Held(AppNetwork.current.proxy))

    override val config: HttpClientEngineConfig
        get() = current.value.engine.config

    override val supportedCapabilities: Set<HttpClientEngineCapability<*>>
        get() = current.value.engine.supportedCapabilities

    // The local network never goes through the proxy, as on Android and Desktop: a session's exception
    // list matches host suffixes only (`Network/proxy_config.h`), so a LAN address would reach the proxy.
    private val direct = lazy { build(null) }

    override suspend fun execute(data: HttpRequestData): HttpResponseData {
        val proxy = AppNetwork.current.proxy
        val engine = if (proxy != null && isLocalHost(data.url.host)) direct.value else engineFor(proxy)
        return engine.execute(data)
    }

    private fun engineFor(proxy: AppProxy?): HttpClientEngine {
        while (true) {
            val held = current.value
            if (held.appProxy == proxy) return held.engine
            val fresh = Held(proxy)
            if (current.compareAndSet(held, fresh)) {
                retire(held.engine)
                return fresh.engine
            }
            // Another request swapped first; use its engine instead.
            fresh.engine.close()
        }
    }

    // ATOMIC so the close still runs when this engine is itself being closed.
    @OptIn(kotlinx.coroutines.DelicateCoroutinesApi::class)
    private fun retire(engine: HttpClientEngine) {
        launch(start = CoroutineStart.ATOMIC) {
            try {
                delay(1.minutes)
            } finally {
                engine.close()
            }
        }
    }

    override fun close() {
        super.close()
        current.value.engine.close()
        if (direct.isInitialized()) direct.value.close()
    }

    private inner class Held(
        val appProxy: AppProxy?,
    ) {
        val engine: HttpClientEngine = build(appProxy)
    }

    // A parameter, not Held's property: inside the config block a bare `proxy` would be Ktor's own.
    private fun build(appProxy: AppProxy?): HttpClientEngine =
        Darwin.create {
            block()
            if (appProxy != null) {
                // The proxy saved in Settings, set on the session itself, replaces the older dictionary
                // Ktor would build from `proxy` (HTTP keys only, so https bypassed it).
                proxy = null
                configureSession { applyAppProxy(appProxy) }
                if (!supportsAppProxy() && appProxy.kind == ProxyKind.HTTP && appProxy.hasCredentials) {
                    // iOS 16 sends the proxy's account through the challenge; iOS 17 carries it in the config.
                    val previous = challengeHandler
                    handleChallenge { session, task, challenge, completionHandler ->
                        if (!answerProxyChallenge(challenge, completionHandler)) {
                            previous?.invoke(session, task, challenge, completionHandler)
                                ?: completionHandler(NSURLSessionAuthChallengePerformDefaultHandling, challenge.proposedCredential)
                        }
                    }
                }
            }
        }
}
