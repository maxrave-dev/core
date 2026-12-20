package com.maxrave.ktorext

import io.ktor.client.engine.HttpClientEngineConfig
import io.ktor.client.engine.HttpClientEngineFactory
import io.ktor.client.engine.cio.CIO

// Not the shared Darwin engine: see lanHttpEngine in commonMain.
actual fun lanHttpEngine(): HttpClientEngineFactory<HttpClientEngineConfig> = CIO
