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

package com.maxrave.kotlinytmusicscraper.utils

import okio.ByteString.Companion.encodeUtf8
import kotlin.time.Clock

actual fun ByteArray.toHex(): String = joinToString(separator = "") { (it.toInt() and 0xff).toString(16).padStart(2, '0') }

actual fun sha1(str: String): String = str.encodeUtf8().sha1().hex()

internal actual fun currentEpochSecond(): Long = Clock.System.now().epochSeconds
