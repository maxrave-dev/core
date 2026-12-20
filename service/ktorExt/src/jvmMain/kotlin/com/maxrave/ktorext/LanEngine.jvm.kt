package com.maxrave.ktorext

import io.ktor.client.engine.HttpClientEngineConfig
import io.ktor.client.engine.HttpClientEngineFactory

actual fun lanHttpEngine(): HttpClientEngineFactory<HttpClientEngineConfig> = getEngine()
