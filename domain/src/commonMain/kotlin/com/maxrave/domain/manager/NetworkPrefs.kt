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

/**
 * Keys of the batch 4 settings, kept as plain DataStore strings through
 * [DataStoreManager.getString]/[DataStoreManager.putString]. They live in the settings file, so they
 * ride in backups; none is carried by Library sync.
 */
object NetworkPrefs {
    /** `DohProvider.id`; empty or missing = Secure DNS off. */
    const val DOH_PROVIDER = "doh_provider"

    /** The URL typed for the Custom choice; kept when another choice is picked. */
    const val DOH_CUSTOM_URL = "doh_custom_url"

    /** [DataStoreManager.TRUE] while "Downloaded music only" is on. */
    const val OFFLINE_ONLY = "offline_only"

    /** A `QUALITY` label for metered networks; empty or missing = same as Wi-Fi. */
    const val MOBILE_QUALITY = "quality_mobile"

    /** A `VIDEO_QUALITY` label for metered networks; empty or missing = same as Wi-Fi. */
    const val MOBILE_VIDEO_QUALITY = "video_quality_mobile"

    /** [DataStoreManager.TRUE] to load artwork at the size it is shown while on a metered network. */
    const val SMALLER_ARTWORK_MOBILE = "smaller_artwork_mobile"
}
