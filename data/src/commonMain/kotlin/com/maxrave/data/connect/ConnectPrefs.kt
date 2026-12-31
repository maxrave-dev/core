package com.maxrave.data.connect

/** DataStore keys for SimpMusic Connect. Device-bound: none of these may ride along in a sync. */
object ConnectPrefs {
    /** The group's code, normalized (16 characters, no dashes). Absent = not set up. */
    const val CODE = "connect_code"
    const val DEVICE_ID = "connect_device_id"
    const val DEVICE_NAME = "connect_device_name"
    const val SERVER_URL = "connect_server_url"

    /**
     * The relay used when the user has not set one. Empty: deploy `server/connect-relay` (see its
     * README) and put its address here, so new installs need no setup beyond the group code. While
     * it is empty, Connect reports "no server" until the user enters one on the Devices page.
     */
    const val DEFAULT_SERVER_URL = ""
}
