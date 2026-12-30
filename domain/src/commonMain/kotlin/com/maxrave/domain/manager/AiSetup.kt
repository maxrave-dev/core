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

package com.maxrave.domain.manager

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged

/** Whether [provider] answers without a key and has a model of its own: Kilo, and Apple's where this device has it. */
fun isKeylessAi(provider: String): Boolean = provider == DataStoreManager.AI_PROVIDER_KILO || isOnDevice(provider) && OnDeviceAi.model != null

/** A key is no use to it: it is there or it is not, also where the settings of another device were restored. */
private fun isOnDevice(provider: String) = provider == DataStoreManager.AI_PROVIDER_APPLE

/** Whether [provider] can be asked with [key], which can be empty. */
fun canAskAi(
    provider: String,
    key: String,
): Boolean = isKeylessAi(provider) || !isOnDevice(provider) && key.isNotEmpty()

/** Whether there is an AI to ask: a key, and a model where the provider has none of its own. */
val DataStoreManager.isAiSetUp: Flow<Boolean>
    get() =
        combine(aiProvider, aiApiKey, customModelId) { provider, key, model ->
            canAskAi(provider, key) && (isKeylessAi(provider) || provider !in DataStoreManager.AI_PROVIDER_PRESETS || model.isNotEmpty())
        }.distinctUntilChanged()

/**
 * Whether the taste card has somebody to ask. What was listened to goes to nobody but the provider whose key the user has
 * put in, and to the model of the device, where it stays.
 */
val DataStoreManager.canReadTaste: Flow<Boolean>
    get() =
        combine(aiProvider, aiApiKey) { provider, key ->
            if (isOnDevice(provider)) OnDeviceAi.model != null else key.isNotBlank()
        }.distinctUntilChanged()

/** What the provider calls itself, null for an endpoint of the user's own. */
fun aiProviderName(provider: String): String? =
    when (provider) {
        DataStoreManager.AI_PROVIDER_OPENAI -> "OpenAI"
        DataStoreManager.AI_PROVIDER_GEMINI -> "Gemini"
        // Without what Settings adds behind it in brackets.
        else -> DataStoreManager.AI_PROVIDER_PRESETS[provider]?.substringBefore(" (")
    }

/** Kilo asks for no key, and has the one model. The key goes, as it does when Kilo is picked in Settings. */
suspend fun DataStoreManager.useKilo() {
    setAIApiKey("")
    setCustomModelId(DataStoreManager.AI_KILO_MODEL)
    setAIProvider(DataStoreManager.AI_PROVIDER_KILO)
}
