package org.simpmusic.loginsync

import io.ktor.client.engine.HttpClientEngineConfig
import io.ktor.client.engine.HttpClientEngineFactory
import io.ktor.client.engine.cio.CIO

// Not the shared Darwin engine: see syncHttpEngine in commonMain.
internal actual fun syncHttpEngine(): HttpClientEngineFactory<HttpClientEngineConfig> = CIO
