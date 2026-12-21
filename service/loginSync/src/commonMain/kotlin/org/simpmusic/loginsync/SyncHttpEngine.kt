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
