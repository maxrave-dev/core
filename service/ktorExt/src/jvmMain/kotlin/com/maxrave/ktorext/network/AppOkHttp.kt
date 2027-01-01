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

import kotlinx.coroutines.runBlocking
import okhttp3.Authenticator
import okhttp3.Connection
import okhttp3.ConnectionPool
import okhttp3.Credentials
import okhttp3.Dns
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.Route
import okhttp3.dnsoverhttps.DnsOverHttps
import okhttp3.internal.OkHttpInternalApi
import okhttp3.internal.connection.RealConnection
import java.io.IOException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.ProxySelector
import java.net.SocketAddress
import java.net.URI
import java.util.Collections
import java.util.WeakHashMap
import java.util.concurrent.atomic.AtomicInteger

// Keep this file identical to the androidMain copy.

/**
 * Puts the app's network settings on an OkHttp client: Secure DNS, the proxy (with its account when
 * it is an HTTP proxy) and "Downloaded music only". Each of them reads [AppNetwork.current] when a
 * connection is made, so the client is built once and still follows every later change.
 */
fun OkHttpClient.Builder.applyAppNetwork(): OkHttpClient.Builder =
    connectionPool(AppConnections.newPool())
        .dns(AppDns)
        .proxySelector(AppProxySelector)
        .proxyAuthenticator(AppProxyAuthenticator)
        .addInterceptor(OfflineOnlyInterceptor)
        .addInterceptor(RetryOnStaleRouteInterceptor)
        .addNetworkInterceptor(RouteMatchesSettingsInterceptor)
        // Again for every hop: OkHttp follows redirects after the application interceptors, so a
        // local server redirecting out would otherwise get through.
        .addNetworkInterceptor(OfflineOnlyInterceptor)

/**
 * The connection pools of every client [applyAppNetwork] builds. OkHttp takes a pooled connection
 * before it asks the proxy selector or the DNS, so a connection opened under the old settings would
 * carry new requests to the same host; a change of settings closes them (onNetworkSettingsChanged).
 * A connection still busy at that moment finishes its exchange, as a stream already playing does.
 */
internal object AppConnections {
    private val pools = Collections.newSetFromMap(WeakHashMap<ConnectionPool, Boolean>())

    /** Bumped by every change of settings. Each connection is stamped with the value it was first used under. */
    private val generation = AtomicInteger()
    private val firstUsedUnder = WeakHashMap<Connection, Int>()

    fun newPool(): ConnectionPool = ConnectionPool().also { pool -> synchronized(pools) { pools += pool } }

    fun evictAll() {
        generation.incrementAndGet()
        synchronized(pools) { pools.toList() }.forEach { it.evictAll() }
    }

    /**
     * Whether [connection] was first used before the settings last changed. This is what catches a
     * change of Secure DNS alone: the route names a proxy, never the resolver that found its address.
     */
    fun isFromEarlierSettings(connection: Connection): Boolean {
        val now = generation.get()
        val stamp = synchronized(firstUsedUnder) { firstUsedUnder.getOrPut(connection) { now } }
        return stamp != now
    }
}

/** The system DNS, or the Secure DNS provider in use. Local names always go to the system DNS. */
object AppDns : Dns {
    @Volatile
    private var resolver: Pair<String, Dns>? = null

    override fun lookup(hostname: String): List<InetAddress> {
        // Before any socket: covers redirect hops too, which the application interceptor never sees.
        if (AppNetwork.current.offlineOnly && !isLocalHost(hostname)) throw OfflineOnlyException(hostname)
        val url = AppNetwork.current.dohUrl
        if (url == null || isLocalHost(hostname)) return Dns.SYSTEM.lookup(hostname)
        return resolverFor(url).lookup(hostname)
    }

    private fun resolverFor(url: String): Dns {
        resolver?.let { (cachedUrl, dns) -> if (cachedUrl == url) return dns }
        val built = build(url)
        resolver = url to built
        return built
    }

    private fun build(url: String): Dns {
        val httpUrl = url.toHttpUrlOrNull() ?: throw IOException("Secure DNS URL is not valid")
        // The resolver's own requests go straight to it, never through the proxy: with a proxy on, the
        // proxy resolves every destination itself, so the one name the app still looks up is the proxy's
        // own, which cannot be reached through the proxy. The queries are encrypted either way.
        val bootstrapClient =
            OkHttpClient
                .Builder()
                .proxy(Proxy.NO_PROXY)
                // A redirect off https would send the query in the clear.
                .followSslRedirects(false)
                .build()
        // A preset's own addresses; a custom server's name is looked up here, once, with the system DNS.
        // Without fixed addresses DnsOverHttps would ask the system DNS again on every new connection.
        val bootstrap =
            DohProvider.forUrl(url)?.bootstrap.orEmpty().map { InetAddress.getByName(it) }
                .ifEmpty { Dns.SYSTEM.lookup(httpUrl.host) }
        return DnsOverHttps
            .Builder()
            .client(bootstrapClient)
            .url(httpUrl)
            // POST, as DohProbe asks: a server the probe passed must answer the app the same way.
            .post(true)
            .includeIPv6(true)
            .resolvePrivateAddresses(true)
            .bootstrapDnsHosts(bootstrap)
            .build()
    }
}

/** The proxy in use for every host except the local network. */
object AppProxySelector : ProxySelector() {
    override fun select(uri: URI?): List<Proxy> {
        val host = uri?.host ?: return NO_PROXY
        if (isLocalHost(host)) return NO_PROXY
        // "Downloaded music only": a redirect hop out of the LAN reaches the route before any network
        // interceptor, and a real proxy would already learn the host from its CONNECT. A proxy on a
        // closed local port fails the hop with nothing leaving the device, IP-literal hosts included.
        val settings = AppNetwork.current
        if (settings.offlineOnly) return OFFLINE_PROXY
        val proxy = settings.proxy ?: return NO_PROXY
        if (proxy.kind == ProxyKind.HTTP) {
            // OkHttp resolves an HTTP proxy's name with its Dns, i.e. AppDns.
            return listOf(Proxy(Proxy.Type.HTTP, InetSocketAddress.createUnresolved(proxy.host, proxy.port)))
        }
        return listOf(socksProxy(proxy.host, proxy.port, settings.dohUrl))
    }

    /**
     * A SOCKS proxy's own name is resolved by the JDK as the socket opens, with the system DNS and never
     * OkHttp's Dns, so with Secure DNS on it is resolved here through [AppDns]. The answer is kept per
     * host, port and resolver: every request then names the same Proxy, which a pooled connection made
     * through it still matches (RouteMatchesSettingsInterceptor). A failed lookup is not kept, and fails
     * the request instead of letting the system DNS answer.
     */
    @Volatile
    private var socks: Pair<Triple<String, Int, String?>, Proxy>? = null

    private fun socksProxy(
        host: String,
        port: Int,
        dohUrl: String?,
    ): Proxy {
        val key = Triple(host, port, dohUrl)
        socks?.let { (cachedKey, cached) -> if (cachedKey == key) return cached }
        val literal = host.contains(':') || host.all { it.isDigit() || it == '.' }
        val address =
            if (dohUrl == null || literal || isLocalHost(host)) {
                InetSocketAddress.createUnresolved(host, port)
            } else {
                val resolved =
                    try {
                        AppDns.lookup(host).firstOrNull()
                    } catch (_: IOException) {
                        null
                    } ?: return UNRESOLVED_SOCKS
                InetSocketAddress(resolved, port)
            }
        return Proxy(Proxy.Type.SOCKS, address).also { socks = key to it }
    }

    override fun connectFailed(
        uri: URI?,
        sa: SocketAddress?,
        ioe: IOException?,
    ) = Unit

    private val NO_PROXY = listOf(Proxy.NO_PROXY)

    private val OFFLINE_PROXY = listOf(Proxy(Proxy.Type.HTTP, InetSocketAddress("127.0.0.1", 1)))

    /** A SOCKS proxy whose name Secure DNS could not resolve: a closed local port, so nothing leaves. */
    private val UNRESOLVED_SOCKS = Proxy(Proxy.Type.SOCKS, InetSocketAddress("127.0.0.1", 1))
}

/**
 * Answers an HTTP proxy's 407 with the account saved in Settings. A SOCKS proxy's account goes
 * through `java.net.Authenticator` instead, which the data layer sets.
 */
object AppProxyAuthenticator : Authenticator {
    override fun authenticate(
        route: Route?,
        response: Response,
    ): Request? {
        val proxy = AppNetwork.current.proxy ?: return null
        if (proxy.kind != ProxyKind.HTTP || !proxy.hasCredentials) return null
        // Only to the proxy the account belongs to: a connection made before the proxy was changed
        // still asks the old one.
        val asking = route?.proxy?.address() as? InetSocketAddress
        if (asking != null && (!asking.hostString.equals(proxy.host, ignoreCase = true) || asking.port != proxy.port)) return null
        // Already sent and refused: asking again would loop.
        if (response.request.header("Proxy-Authorization") != null) return null
        return response.request
            .newBuilder()
            .header("Proxy-Authorization", Credentials.basic(proxy.username, proxy.password))
            .build()
    }
}

/** A request that met a connection made under earlier network settings; [RetryOnStaleRouteInterceptor] sends it again. */
class StaleRouteException : IOException("Network settings changed, reconnecting")

/**
 * A pooled connection made under earlier settings must not carry a new request: OkHttp hands out a
 * pooled connection before it asks the proxy selector or the DNS, and evicting the pools
 * ([AppConnections]) cannot close one that was busy at the time, which then goes back into its pool.
 * A connection whose proxy is not the one the selector names now, or that was first used before the
 * settings last changed (a new Secure DNS choice leaves the proxy as it was), is retired here, before
 * anything is sent on it: it takes no new request, while the streams an HTTP/2 connection still carries
 * finish on it (a song already playing), and OkHttp closes it once they have. Closing its socket instead
 * would cut those streams too. A connection opened just before a change and first used just after it
 * is taken as new: the window is one handshake.
 */
@OptIn(OkHttpInternalApi::class)
object RouteMatchesSettingsInterceptor : Interceptor {
    override fun intercept(chain: Interceptor.Chain): Response {
        val connection = chain.connection() ?: return chain.proceed(chain.request())
        val wanted = AppProxySelector.select(chain.request().url.toUri()).firstOrNull() ?: Proxy.NO_PROXY
        if (connection.route().proxy != wanted || AppConnections.isFromEarlierSettings(connection)) {
            if (connection is RealConnection) connection.noNewExchanges() else connection.socket().close()
            throw StaleRouteException()
        }
        return chain.proceed(chain.request())
    }
}

/**
 * Sends a request again after [RouteMatchesSettingsInterceptor] turned its connection away. OkHttp's own
 * retry does not: it retries only failures its codec recorded on the exchange. Nothing was sent, so the
 * body (if any) is still unread. Bounded, in case settings keep changing under the request.
 */
object RetryOnStaleRouteInterceptor : Interceptor {
    override fun intercept(chain: Interceptor.Chain): Response {
        var attempt = 1
        while (true) {
            try {
                return chain.proceed(chain.request())
            } catch (stale: StaleRouteException) {
                if (attempt++ >= MAX_ATTEMPTS) throw stale
            }
        }
    }

    private const val MAX_ATTEMPTS = 3
}

/** Fails every request outside the local network while "Downloaded music only" is on. */
object OfflineOnlyInterceptor : Interceptor {
    override fun intercept(chain: Interceptor.Chain): Response {
        // OkHttp calls this on its own threads; a request made as the app starts waits for the saved settings.
        if (!AppNetwork.isLoaded) runBlocking { AppNetwork.awaitLoaded() }
        val host = chain.request().url.host
        if (AppNetwork.current.offlineOnly && !isLocalHost(host)) throw OfflineOnlyException(host)
        return chain.proceed(chain.request())
    }
}
