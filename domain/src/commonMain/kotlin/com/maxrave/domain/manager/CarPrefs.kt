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
