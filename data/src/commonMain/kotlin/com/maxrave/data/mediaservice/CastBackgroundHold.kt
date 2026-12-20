package com.maxrave.data.mediaservice

/**
 * iOS only: keeps a LAN cast alive a little while the app is in the background (the phone plays no
 * sound, so iOS would suspend it and the proxy with it). [onExpire] runs just before iOS's time is up.
 * Android keeps the session in its media service; the Desktop never suspends.
 */
internal expect class CastBackgroundHold() {
    fun begin(onExpire: () -> Unit)

    fun end()
}
