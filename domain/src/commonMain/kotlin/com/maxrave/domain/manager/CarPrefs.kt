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

/** Android Auto and car lights settings, read through DataStoreManager.getString/putString. */
object CarPrefs {
    /** The local playlist id the car's Quick add puts the playing song in; empty when none was chosen. */
    const val QUICK_ADD_PLAYLIST = "car_quick_add_playlist"

    const val LIGHTS_ENABLED = "car_lights_enabled"
    const val LIGHTS_AUTO_CONNECT = "car_lights_auto_connect"

    /** The saved light's Bluetooth address. */
    const val LIGHTS_ADDRESS = "car_lights_address"

    /** The saved light's advertised name, which tells its family (one zone or three). */
    const val LIGHTS_NAME = "car_lights_name"
    const val LIGHTS_ZONE_CENTRAL = "car_lights_zone_central"
    const val LIGHTS_ZONE_DOORS = "car_lights_zone_doors"
    const val LIGHTS_ZONE_REAR = "car_lights_zone_rear"

    // Zone roles.
    const val ROLE_PRIMARY = "PRIMARY"
    const val ROLE_SECONDARY = "SECONDARY"
    const val ROLE_OFF = "OFF"
}
