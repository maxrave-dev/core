package org.simpmusic.loginsync

import com.maxrave.ktorext.getEngine
import io.ktor.client.engine.HttpClientEngineConfig
import io.ktor.client.engine.HttpClientEngineFactory

internal actual fun syncHttpEngine(): HttpClientEngineFactory<HttpClientEngineConfig> = getEngine()
