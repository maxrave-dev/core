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

package com.maxrave.ktorext.network

import io.ktor.client.engine.HttpClientEngineConfig
import io.ktor.client.engine.HttpClientEngineFactory
import io.ktor.client.engine.darwin.Darwin
import kotlinx.cinterop.CFunction
import kotlinx.cinterop.COpaquePointer
import kotlinx.cinterop.COpaquePointerVar
import kotlinx.cinterop.invoke
import kotlinx.cinterop.pointed
import kotlinx.cinterop.reinterpret
import kotlinx.cinterop.useContents
import kotlinx.cinterop.value
import platform.CoreFoundation.CFRelease
import platform.CoreFoundation.CFRetain
import platform.CoreFoundation.CFStringRef
import platform.CoreFoundation.kCFStreamPropertySOCKSPassword
import platform.CoreFoundation.kCFStreamPropertySOCKSUser
import platform.Foundation.CFBridgingRelease
import platform.Foundation.CFBridgingRetain
import platform.Foundation.NSProcessInfo
import platform.Foundation.NSURLSessionConfiguration
import platform.Foundation.NSURLAuthenticationChallenge
import platform.Foundation.NSURLCredential
import platform.Foundation.NSURLCredentialPersistence
import platform.Foundation.NSURLSessionAuthChallengeDisposition
import platform.Foundation.NSURLSessionAuthChallengeUseCredential
import platform.Foundation.create
import platform.Network.nw_endpoint_create_host
import platform.Network.nw_endpoint_create_url
import platform.Network.nw_proxy_config_add_excluded_domain
import platform.Network.nw_proxy_config_create_http_connect
import platform.Network.nw_proxy_config_create_socksv5
import platform.Network.nw_proxy_config_set_username_and_password
import platform.Network.nw_proxy_config_t
import platform.Network.nw_resolver_config_add_server_address
import platform.Network.nw_resolver_config_create_https
import platform.Network.nw_resolver_config_t
import platform.Network.proxyConfigurations
import platform.WebKit.WKWebsiteDataStore
import platform.posix.RTLD_NOW
import platform.posix.dlopen
import platform.posix.dlsym

/**
 * Secure DNS on iOS is Apple's own per-app setting: every connection made through the default privacy
 * context (URLSession, and with it Ktor's Darwin engine, the audio cache and downloads) must resolve
 * names over the chosen HTTPS resolver. No capability or entitlement is involved.
 */
internal actual fun onNetworkSettingsChanged(settings: NetworkSettings) {
    val url = settings.dohUrl
    if (url == null) {
        requireEncryptedDns(false, null)
    } else {
        val resolver = nw_resolver_config_create_https(nw_endpoint_create_url(url))
        DohProvider.forUrl(url)?.bootstrap?.forEach { address ->
            nw_resolver_config_add_server_address(resolver, nw_endpoint_create_host(address, "443"))
        }
        requireEncryptedDns(true, resolver)
    }
}

/**
 * Turns encrypted DNS on or off for the default privacy context and flushes its DNS cache. [required] without a
 * [resolver] (Apple could not read the URL) blocks plain DNS instead of quietly going back to it.
 *
 * Never read NW_DEFAULT_PRIVACY_CONTEXT from Kotlin: at run time it is an Objective-C block, not the object its
 * header declares, and Kotlin/Native throws an uncatchable NSGenericException on turning it into a Kotlin object.
 * That crashed 2.9.0 on every launch once a proxy, Secure DNS or "Downloaded music only" was saved (#3131). So
 * the context stays a raw pointer here. All three symbols exist from iOS 14.
 */
private fun requireEncryptedDns(
    required: Boolean,
    resolver: nw_resolver_config_t?,
) {
    // The cast picks one of dlopen's two overloads; a null path means the running app itself.
    val process = dlopen(null as String?, RTLD_NOW)
    val context =
        dlsym(process, "_nw_privacy_context_default_context")
            ?.reinterpret<COpaquePointerVar>()
            ?.pointed
            ?.value ?: return
    val requireEncrypted =
        dlsym(process, "nw_privacy_context_require_encrypted_name_resolution")
            ?.reinterpret<CFunction<(COpaquePointer?, Boolean, COpaquePointer?) -> Unit>>() ?: return
    val flushCache =
        dlsym(process, "nw_privacy_context_flush_cache")
            ?.reinterpret<CFunction<(COpaquePointer?) -> Unit>>() ?: return
    val config = CFBridgingRetain(resolver)
    requireEncrypted(context, required, config)
    if (config != null) CFRelease(config)
    flushCache(context)
}

internal actual fun plainEngine(): HttpClientEngineFactory<HttpClientEngineConfig> = Darwin

/** `URLSessionConfiguration.proxyConfigurations` exists from iOS 17. */
fun supportsAppProxy(): Boolean = NSProcessInfo.processInfo.operatingSystemVersion.useContents { majorVersion >= 17 }

/**
 * Puts a proxy (by default the one saved in Settings) on a session configuration. Local names stay
 * direct, like on Android and Desktop.
 *
 * iOS 17 and later take Apple's proxy configuration, which carries the account too. iOS 16 only has
 * the older proxy dictionary: its SDK names the HTTP keys alone, but CFNetwork also reads
 * "HTTPSEnable"/"HTTPSProxy"/"HTTPSPort", without which every https request would bypass an HTTP
 * proxy. An HTTP proxy's account is then answered from [answerProxyChallenge].
 */
fun NSURLSessionConfiguration.applyAppProxy(proxy: AppProxy? = AppNetwork.current.proxy) {
    if (supportsAppProxy()) {
        proxyConfigurations = if (proxy == null) emptyList<Any>() else listOfNotNull(nwProxyConfig(proxy))
        return
    }
    connectionProxyDictionary =
        when (proxy?.kind) {
            null -> null
            ProxyKind.HTTP ->
                mapOf<Any?, Any?>(
                    "HTTPEnable" to 1,
                    "HTTPProxy" to proxy.host,
                    "HTTPPort" to proxy.port,
                    "HTTPSEnable" to 1,
                    "HTTPSProxy" to proxy.host,
                    "HTTPSPort" to proxy.port,
                    "ExceptionsList" to LEGACY_EXCEPTIONS,
                )
            ProxyKind.SOCKS ->
                buildMap<Any?, Any?> {
                    put("SOCKSEnable", 1)
                    put("SOCKSProxy", proxy.host)
                    put("SOCKSPort", proxy.port)
                    put("ExceptionsList", LEGACY_EXCEPTIONS)
                    // A SOCKS proxy never answers with a challenge: iOS 16 takes its account in the
                    // dictionary, under CFStream's own keys (iOS 17 has it in the proxy configuration).
                    if (proxy.hasCredentials) {
                        put(cfKey(kCFStreamPropertySOCKSUser), proxy.username)
                        put(cfKey(kCFStreamPropertySOCKSPassword), proxy.password)
                    }
                }
        }
}

/**
 * The proxy saved in Settings for WebKit, whose web views (the sign-in pages) do their networking in a
 * process of their own and never see the app's URL sessions. iOS 17 and later; iOS 16 WebKit has no
 * proxy setting, so there they connect as the system does.
 */
fun applyAppProxyToWebKit(
    store: WKWebsiteDataStore,
    proxy: AppProxy? = AppNetwork.current.proxy,
) {
    if (!supportsAppProxy()) return
    store.proxyConfigurations = if (proxy == null) emptyList<Any>() else listOfNotNull(nwProxyConfig(proxy))
}

/** The string a CFString key constant holds, as a key of a dictionary handed to Foundation. */
private fun cfKey(key: CFStringRef?): Any? = CFBridgingRelease(CFRetain(key))

private val EXCLUDED_DOMAINS = listOf("local", "lan", "home", "internal", "localdomain", "home.arpa", "ts.net", "localhost")

// The iOS 16 dictionary takes host patterns rather than domains.
private val LEGACY_EXCEPTIONS = listOf("localhost", "127.0.0.1", "::1") + EXCLUDED_DOMAINS.filter { it != "localhost" }.map { "*.$it" }

private fun nwProxyConfig(proxy: AppProxy): nw_proxy_config_t? {
    val endpoint = nw_endpoint_create_host(proxy.host, proxy.port.toString()) ?: return null
    val config =
        when (proxy.kind) {
            ProxyKind.HTTP -> nw_proxy_config_create_http_connect(endpoint, null)
            ProxyKind.SOCKS -> nw_proxy_config_create_socksv5(endpoint)
        } ?: return null
    if (proxy.hasCredentials) nw_proxy_config_set_username_and_password(config, proxy.username, proxy.password)
    EXCLUDED_DOMAINS.forEach { nw_proxy_config_add_excluded_domain(config, it) }
    return config
}

/**
 * Gives an HTTP proxy the account saved in Settings when it asks for one. Only sessions whose proxy
 * came from the iOS 16 dictionary are asked: the iOS 17 configuration carries the account itself.
 * Returns false for any other challenge, and for a second ask after the account was refused, so the
 * caller handles those as it did before.
 */
fun answerProxyChallenge(
    challenge: NSURLAuthenticationChallenge,
    completionHandler: (NSURLSessionAuthChallengeDisposition, NSURLCredential?) -> Unit,
): Boolean {
    val space = challenge.protectionSpace
    if (!space.isProxy()) return false
    val proxy = AppNetwork.current.proxy ?: return false
    if (!proxy.hasCredentials || challenge.previousFailureCount > 0) return false
    // Only to the proxy the account belongs to: a session made before the proxy was changed still
    // asks the old one.
    if (!space.host.equals(proxy.host, ignoreCase = true) || space.port != proxy.port.toLong()) return false
    completionHandler(
        NSURLSessionAuthChallengeUseCredential,
        NSURLCredential.create(
            user = proxy.username,
            password = proxy.password,
            persistence = NSURLCredentialPersistence.NSURLCredentialPersistenceForSession,
        ),
    )
    return true
}

/**
 * A key for the proxy part of the settings, for code that keeps one session per proxy. In memory only:
 * it holds the proxy's account, so it must never be logged.
 */
fun appProxySignature(): String = AppNetwork.current.proxy?.toString().orEmpty()
