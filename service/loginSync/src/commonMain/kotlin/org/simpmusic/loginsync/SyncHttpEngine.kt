package org.simpmusic.loginsync

import io.ktor.client.engine.HttpClientEngineConfig
import io.ktor.client.engine.HttpClientEngineFactory

/**
 * The HTTP engine the phone talks to the computer with. Every request of this transport is plain
 * HTTP to an IP address: one on the LAN, or on a VPN such as Tailscale, and the computer lists every
 * address it has, so no fixed set of ranges covers them.
 *
 * Android and Desktop use the app's shared engine. iOS cannot: the shared engine there is Darwin,
 * which runs on URLSession, and App Transport Security refuses plain HTTP to IP addresses on
 * iOS 17 and later. With `NSAllowsLocalNetworking` set, pairing over Tailscale still failed with
 * NSURLError -1022 before any connection was made (2026-12-11), so iOS never even asked for local
 * network access. ATS only governs the URL Loading System, so iOS uses CIO, which talks over
 * sockets. CIO cannot do HTTPS on iOS; this transport never uses HTTPS.
 */
internal expect fun syncHttpEngine(): HttpClientEngineFactory<HttpClientEngineConfig>
