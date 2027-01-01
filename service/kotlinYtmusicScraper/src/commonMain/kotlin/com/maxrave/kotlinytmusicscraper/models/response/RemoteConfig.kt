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

package com.maxrave.kotlinytmusicscraper.models.response

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement

/**
 * Remote app config fetched from GitHub raw on each app launch.
 *
 * Flat schema. All fields are nullable so a partial, malformed, or future version of the
 * file never crashes parsing — a missing field just leaves the corresponding credential
 * empty (TIDAL metadata stays disabled until a valid value is fetched).
 */
@Serializable
data class RemoteConfig(
    @SerialName("tidalClientId")
    val tidalClientId: String? = null,
    @SerialName("tidalClientSecret")
    val tidalClientSecret: String? = null,
    // Launch banners. Kept as raw JSON, so a block of the wrong shape cannot fail the TIDAL fields
    // above; the app decodes it entry by entry and drops what it cannot read. A JSON syntax error
    // anywhere in the file still fails the whole file, TIDAL included.
    @SerialName("promos")
    val promos: JsonElement? = null,
)
