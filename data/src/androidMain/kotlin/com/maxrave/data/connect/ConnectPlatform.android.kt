package com.maxrave.data.connect

import android.content.Context
import android.media.AudioManager
import android.os.Build
import com.maxrave.domain.mediaservice.handler.MediaPlayerHandler
import kotlin.math.roundToInt
import org.koin.mp.KoinPlatform.getKoin

internal actual fun connectPlatformName(): String = "android"

internal actual fun connectDefaultDeviceName(): String {
    val maker = Build.MANUFACTURER.replaceFirstChar { it.uppercase() }
    // "Google Pixel 9 Pro", but not "Samsung Samsung SM-…".
    return if (Build.MODEL.startsWith(maker, ignoreCase = true)) Build.MODEL else "$maker ${Build.MODEL}"
}

internal actual class ConnectVolume actual constructor(
    @Suppress("unused") handler: MediaPlayerHandler,
) {
    private val audioManager: AudioManager
        get() = getKoin().get<Context>().getSystemService(Context.AUDIO_SERVICE) as AudioManager

    actual fun read(): Float? =
        runCatching {
            val max = audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
            if (max <= 0) null else audioManager.getStreamVolume(AudioManager.STREAM_MUSIC).toFloat() / max
        }.getOrNull()

    actual suspend fun write(volume: Float) {
        runCatching {
            val max = audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
            audioManager.setStreamVolume(AudioManager.STREAM_MUSIC, (volume.coerceIn(0f, 1f) * max).roundToInt(), 0)
        }
    }
}
