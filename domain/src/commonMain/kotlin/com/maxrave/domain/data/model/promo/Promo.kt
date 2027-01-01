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

package com.maxrave.domain.data.model.promo

import kotlinx.serialization.Serializable

/**
 * A launch banner from the remote config's `promos` block. Every field has a default, so an entry
 * missing one still decodes and is then skipped by the app; the app decodes entry by entry, so one
 * written with a wrong type drops alone instead of taking the whole list down.
 */
@Serializable
data class Promo(
    /** Names the banner, so the app can tell which ones it has shown. Required. */
    val id: String? = null,
    /** Language code to portrait banner URL. "en" stands in for any language without its own. */
    val image: Map<String, String> = emptyMap(),
    /** A simpmusic:// deep link or an https:// page. */
    val link: String? = null,
    /** Lowest app version that understands [link], e.g. "2.3.0". */
    val minVersion: String? = null,
    /** Conditions the app must meet. One a build does not know hides the banner from that build. */
    val requires: List<String> = emptyList(),
) {
    companion object {
        /** The last fetched `promos` block, kept for the next launch. Dev builds keep their own. */
        fun cacheKey(isDevBuild: Boolean) = if (isDevBuild) "remote_promos_dev" else "remote_promos"

        /** The banners this app version has shown: each banner once per version. */
        fun shownKey(isDevBuild: Boolean) = if (isDevBuild) "promo_shown_dev" else "promo_shown"
    }
}
