package com.maxrave.data.connect

import com.maxrave.domain.mediaservice.handler.MediaPlayerHandler
import platform.UIKit.UIDevice

internal actual fun connectPlatformName(): String = "ios"

internal actual fun connectDefaultDeviceName(): String = UIDevice.currentDevice.name

internal actual class ConnectVolume actual constructor(
    private val handler: MediaPlayerHandler,
) {
    actual fun read(): Float? = handler.player.volume

    actual suspend fun write(volume: Float) {
        handler.player.volume = volume.coerceIn(0f, 1f)
    }
}
