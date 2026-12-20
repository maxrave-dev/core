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
