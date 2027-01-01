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

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.time.Duration.Companion.seconds

/**
 * The network settings every connection the app opens follows: the proxy, Secure DNS (DNS over HTTPS)
 * and "Downloaded music only".
 *
 * The data layer reads them from DataStore and pushes them here ([AppNetwork.update]); everything that
 * opens a connection reads [AppNetwork.current] at the moment it connects, so a change applies to the
 * next request without rebuilding any client. On Android and Desktop that is every OkHttp client
 * (`applyAppNetwork()`), on iOS the default privacy context and each URL session's proxy.
 */
data class NetworkSettings(
    val proxy: AppProxy? = null,
    val doh: DohProvider? = null,
    val dohCustomUrl: String = "",
    val offlineOnly: Boolean = false,
) {
    /** The DNS-over-HTTPS endpoint in use, or null for the system's own DNS. */
    val dohUrl: String?
        get() =
            when (doh) {
                null -> null
                DohProvider.CUSTOM -> dohCustomUrl.trim().takeIf { isDohUrl(it) }
                else -> doh.url
            }
}

enum class ProxyKind { HTTP, SOCKS }

data class AppProxy(
    val kind: ProxyKind,
    val host: String,
    val port: Int,
    val username: String = "",
    val password: String = "",
) {
    val hasCredentials: Boolean get() = username.isNotEmpty() && password.isNotEmpty()
}

/**
 * The Secure DNS choices. [id] is what DataStore stores, so it never changes. [bootstrap] are the
 * provider's own published addresses, so finding the resolver does not itself go through the
 * network's DNS (the one thing Secure DNS is there to avoid).
 */
enum class DohProvider(
    val id: String,
    val label: String,
    val url: String,
    val bootstrap: List<String>,
) {
    CLOUDFLARE("cloudflare", "Cloudflare", "https://cloudflare-dns.com/dns-query", listOf("1.1.1.1", "1.0.0.1")),
    GOOGLE("google", "Google", "https://dns.google/dns-query", listOf("8.8.8.8", "8.8.4.4")),
    ADGUARD("adguard", "AdGuard", "https://dns.adguard-dns.com/dns-query", listOf("94.140.14.14", "94.140.15.15")),
    QUAD9("quad9", "Quad9", "https://dns.quad9.net/dns-query", listOf("9.9.9.9", "149.112.112.112")),
    CUSTOM("custom", "Custom", "", emptyList()),
    ;

    companion object {
        fun fromId(id: String?): DohProvider? = entries.firstOrNull { it.id == id }

        /** The preset serving [url], so a custom URL that names a preset still gets its bootstrap. */
        fun forUrl(url: String): DohProvider? = entries.firstOrNull { it != CUSTOM && it.url == url }
    }
}

object AppNetwork {
    private val state = MutableStateFlow(NetworkSettings())
    private val loaded = CompletableDeferred<Unit>()

    val settings: StateFlow<NetworkSettings> = state.asStateFlow()

    val current: NetworkSettings get() = state.value

    /** Whether the saved settings have been read once since the process started. */
    val isLoaded: Boolean get() = loaded.isCompleted

    fun update(settings: NetworkSettings) {
        if (state.value != settings) {
            state.value = settings
            onNetworkSettingsChanged(settings)
        }
        // After the platform hook, so a request let through by awaitLoaded already meets the new settings.
        loaded.complete(Unit)
    }

    /**
     * Waits until the saved settings have been read, so a request made as the app starts follows them
     * instead of the all-off defaults. The settings come from DataStore within milliseconds; if they
     * have not come in [LOAD_WAIT], the defaults are taken from then on rather than holding every request.
     */
    suspend fun awaitLoaded() {
        if (loaded.isCompleted) return
        if (withTimeoutOrNull(LOAD_WAIT) { loaded.await() } == null) loaded.complete(Unit)
    }

    private val LOAD_WAIT = 3.seconds
}

/** Platform side effects of a change; only iOS has any (the default privacy context's resolver). */
internal expect fun onNetworkSettingsChanged(settings: NetworkSettings)

/** Thrown for a request made while "Downloaded music only" is on; the app treats it like being offline. */
class OfflineOnlyException(
    host: String,
) : kotlinx.io.IOException("Downloaded music only is on, $host was not contacted")

/** An `https://` URL with a host: the only shape a DNS-over-HTTPS endpoint can have. */
fun isDohUrl(url: String): Boolean {
    val trimmed = url.trim()
    if (!trimmed.startsWith("https://", ignoreCase = true)) return false
    val host = trimmed.substring("https://".length).substringBefore('/').substringBefore('?').substringBefore('#')
    return host.isNotBlank() && !host.contains(' ')
}

/**
 * Whether [host] is on the user's own network: loopback, private and link-local ranges, Tailscale's
 * 100.64.0.0/10, unique-local IPv6, `localhost`, a bare name with no dot, or a suffix only a local
 * resolver answers (`.local`, `.lan`, `.home`, `.internal`, `.localdomain`, `.home.arpa`, Tailscale's
 * `.ts.net`).
 *
 * Such hosts never go through the proxy, never through Secure DNS (a public resolver cannot know
 * them), and stay reachable while "Downloaded music only" is on, so Library sync, Login sync and an
 * AI server at home keep working.
 */
fun isLocalHost(host: String): Boolean {
    val h = host.trim().trim('[', ']').lowercase().removeSuffix(".")
    if (h.isEmpty()) return false
    if (h == "localhost" || h.endsWith(".localhost")) return true
    ipv4(h)?.let { return isLocalIpv4(it) }
    if (h.contains(':')) return isLocalIpv6(h)
    if (!h.contains('.')) return true
    return LOCAL_SUFFIXES.any { h == it.removePrefix(".") || h.endsWith(it) }
}

private val LOCAL_SUFFIXES = listOf(".local", ".lan", ".home", ".internal", ".localdomain", ".home.arpa", ".ts.net")

private fun ipv4(host: String): IntArray? {
    val parts = host.split('.')
    if (parts.size != 4) return null
    val octets = IntArray(4)
    for ((i, part) in parts.withIndex()) {
        if (part.isEmpty() || part.length > 3 || !part.all { it.isDigit() }) return null
        val value = part.toInt()
        if (value > 255) return null
        octets[i] = value
    }
    return octets
}

private fun isLocalIpv4(o: IntArray): Boolean =
    o[0] == 127 ||
        o[0] == 10 ||
        (o[0] == 172 && o[1] in 16..31) ||
        (o[0] == 192 && o[1] == 168) ||
        (o[0] == 169 && o[1] == 254) ||
        (o[0] == 100 && o[1] in 64..127)

private fun isLocalIpv6(host: String): Boolean {
    val h = host.substringBefore('%')
    if (h == "::1") return true
    val first = h.substringBefore(':')
    val value = first.toIntOrNull(16) ?: return false
    // fc00::/7 unique local, fe80::/10 link local.
    return (value and 0xfe00) == 0xfc00 || (value and 0xffc0) == 0xfe80
}
