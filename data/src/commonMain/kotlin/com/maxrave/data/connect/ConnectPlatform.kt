package com.maxrave.data.connect

import com.maxrave.domain.mediaservice.handler.MediaPlayerHandler

/** android, windows, linux, macos or ios. */
internal expect fun connectPlatformName(): String

/** What this device is called until the user renames it: the phone's model, the computer's name. */
internal expect fun connectDefaultDeviceName(): String

/**
 * The volume another device sees and moves.
 *
 * On a phone that is the system media volume, the one its buttons change, as with Spotify Connect;
 * on a computer it is the app's own level, since the desktop has no per-app system stream to drive.
 */
internal expect class ConnectVolume(
    handler: MediaPlayerHandler,
) {
    /** 0..1, or null when it cannot be read. */
    fun read(): Float?

    suspend fun write(volume: Float)
}
