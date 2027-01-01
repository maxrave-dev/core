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

package com.maxrave.ktorext

import io.ktor.client.engine.HttpClientEngineConfig
import io.ktor.client.engine.HttpClientEngineFactory

/**
 * The engine for plain HTTP to a host on the user's own network (a TV's UPnP control URL, a
 * ListenBrainz-compatible server at home). Android and Desktop use [getEngine]. iOS uses CIO: the
 * shared engine there is Darwin, and App Transport Security refuses plain HTTP to an IP address on
 * iOS 17+ even with `NSAllowsLocalNetworking` (NSURLError -1022, measured for Login sync on
 * 2026-12-11). CIO talks over sockets, which ATS does not govern; it cannot do HTTPS on iOS, so
 * HTTPS keeps using [getEngine].
 */
expect fun lanHttpEngine(): HttpClientEngineFactory<HttpClientEngineConfig>
