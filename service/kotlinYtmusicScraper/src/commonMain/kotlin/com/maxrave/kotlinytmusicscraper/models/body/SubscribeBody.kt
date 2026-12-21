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

package com.maxrave.kotlinytmusicscraper.models.body

import com.maxrave.kotlinytmusicscraper.models.Context
import kotlinx.serialization.Serializable

/**
 * Body for `subscription/subscribe` and `subscription/unsubscribe`.
 *
 * [channelIds] is a list because the endpoint accepts several channels at once, even though a
 * Follow only ever concerns one.
 *
 * [params] is optional and left null: the token carried by a channel page's subscribe button is
 * not required for the call to succeed, so the channel id alone is enough to act on.
 */
@Serializable
data class SubscribeBody(
    val context: Context,
    val channelIds: List<String>,
    val params: String? = null,
)
