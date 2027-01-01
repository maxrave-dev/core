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

import kotlin.concurrent.Volatile

/** The AI model of the device itself: Apple's, from iOS 26 and macOS 26 on. */
interface OnDeviceModel {
    /** Whether this device can have it. It may still have to be switched on or downloaded, which [answer] tells then. */
    suspend fun isPossible(): Boolean

    /**
     * Takes a request of Chat Completions, without a model, and answers with `{"message": {...}}` or with
     * `{"error": {"kind": "unavailable|too_long|refused|busy|failed", "message": "..."}}` (AppleModel.swift).
     */
    suspend fun answer(request: String): String
}

/** Where the app puts the model as it starts. Null wherever there is none: Android, Windows, Linux, and older systems of Apple. */
object OnDeviceAi {
    @Volatile var model: OnDeviceModel? = null
}
