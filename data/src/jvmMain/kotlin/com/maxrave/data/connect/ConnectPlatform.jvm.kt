package com.maxrave.data.connect

import com.maxrave.domain.mediaservice.handler.MediaPlayerHandler
import com.maxrave.domain.mediaservice.handler.PlayerEvent
import java.io.File
import java.net.InetAddress

private val osName: String = System.getProperty("os.name").orEmpty().lowercase()

internal actual fun connectPlatformName(): String =
    when {
        osName.contains("win") -> "windows"
        osName.contains("mac") -> "macos"
        else -> "linux"
    }

internal actual fun connectDefaultDeviceName(): String {
    val host =
        System.getenv("COMPUTERNAME")
            ?: runCatching { File("/etc/hostname").readText().trim() }.getOrNull()?.takeIf { it.isNotBlank() }
            ?: System.getenv("HOSTNAME")
            ?: runCatching { InetAddress.getLocalHost().hostName }.getOrNull()
            ?: "Computer"
    val os =
        when (connectPlatformName()) {
            "windows" -> "Windows"
            "macos" -> "macOS"
            else -> "Linux"
        }
    return "$host ($os)"
}

internal actual class ConnectVolume actual constructor(
    private val handler: MediaPlayerHandler,
) {
    actual fun read(): Float? = handler.controlState.value.volume

    actual suspend fun write(volume: Float) {
        handler.onPlayerEvent(PlayerEvent.UpdateVolume(volume.coerceIn(0f, 1f)))
    }
}
