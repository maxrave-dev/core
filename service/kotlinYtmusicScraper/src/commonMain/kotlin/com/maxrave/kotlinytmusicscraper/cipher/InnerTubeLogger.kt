/*
 * SimpMusic - https://github.com/maxrave-dev/SimpMusic
 * Portions adapted from MetrolistGroup/innertubex (https://github.com/MetrolistGroup/innertubex), GPL-3.0.
 *   Their copyright stays with the original authors.
 * Modifications Copyright (C) 2023-present maxrave-dev and contributors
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

package com.maxrave.kotlinytmusicscraper.cipher

enum class InnerTubeLogLevel {
    DEBUG,
    INFO,
    WARN,
    ERROR,
}

data class InnerTubeLogEvent(
    val level: InnerTubeLogLevel,
    val tag: String,
    val message: String,
    val mediaId: String? = null,
    val details: Map<String, String> = emptyMap(),
)

fun interface InnerTubeLogger {
    fun log(event: InnerTubeLogEvent)

    companion object {
        val NONE = InnerTubeLogger {}
    }
}

internal fun InnerTubeLogger.d(
    tag: String,
    message: String,
    mediaId: String? = null,
    details: Map<String, String> = emptyMap(),
) = log(InnerTubeLogEvent(InnerTubeLogLevel.DEBUG, tag, message, mediaId, details))

internal fun InnerTubeLogger.i(
    tag: String,
    message: String,
    mediaId: String? = null,
    details: Map<String, String> = emptyMap(),
) = log(InnerTubeLogEvent(InnerTubeLogLevel.INFO, tag, message, mediaId, details))

internal fun InnerTubeLogger.w(
    tag: String,
    message: String,
    mediaId: String? = null,
    details: Map<String, String> = emptyMap(),
) = log(InnerTubeLogEvent(InnerTubeLogLevel.WARN, tag, message, mediaId, details))

internal fun InnerTubeLogger.e(
    tag: String,
    message: String,
    mediaId: String? = null,
    details: Map<String, String> = emptyMap(),
) = log(InnerTubeLogEvent(InnerTubeLogLevel.ERROR, tag, message, mediaId, details))
