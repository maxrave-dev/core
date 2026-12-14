package com.maxrave.domain.data.model.connect

/** Where this device stands with SimpMusic Connect. */
enum class ConnectStatus {
    /** Not set up on this device, or switched off. */
    OFF,

    /** Set up, but no relay address yet. */
    NO_SERVER,
    CONNECTING,
    ONLINE,
}

/** A track as another device describes it: enough to show it, not to play it. */
data class ConnectTrack(
    val videoId: String,
    val title: String,
    val artist: String,
    val thumbnail: String?,
    val durationMs: Long,
)

/**
 * Another of the user's devices, as it last reported itself.
 *
 * [positionMs] was true at [positionAtMs] (this device's epoch clock); [positionNow] moves it forward
 * while the device is playing, so a progress bar keeps running between reports.
 */
data class ConnectDevice(
    val id: String,
    val name: String,
    /** android, windows, linux, macos or ios. */
    val platform: String,
    val isPlaying: Boolean,
    val track: ConnectTrack?,
    val positionMs: Long,
    val positionAtMs: Long,
    val durationMs: Long,
    /** 0..1, or null when that device cannot report it. */
    val volume: Float?,
    val shuffle: Boolean,
    /** 0 off, 1 all, 2 one. */
    val repeat: Int,
    val queue: List<ConnectTrack>,
    /** Absolute queue index of [queue]'s first entry on that device, for [ConnectCommand.PlayIndex]. */
    val queueOffset: Int,
    /** Absolute index of the playing track in that device's queue. */
    val queueIndex: Int,
) {
    fun positionNow(nowMs: Long): Long {
        val moved = if (isPlaying) (nowMs - positionAtMs).coerceAtLeast(0L) else 0L
        val position = positionMs + moved
        return if (durationMs > 0) position.coerceAtMost(durationMs) else position
    }
}

data class ConnectState(
    val status: ConnectStatus = ConnectStatus.OFF,
    /** The connect code, formatted for reading, while set up. Shown so another device can join. */
    val code: String? = null,
    val selfId: String = "",
    val selfName: String = "",
    val serverUrl: String = "",
    /** The other devices online in the group, the ones playing first. */
    val devices: List<ConnectDevice> = emptyList(),
)

/** What one device can ask another to do. */
sealed interface ConnectCommand {
    data class SetPlaying(
        val playing: Boolean,
    ) : ConnectCommand

    data object Next : ConnectCommand

    data object Previous : ConnectCommand

    data class Seek(
        val positionMs: Long,
    ) : ConnectCommand

    data class Volume(
        val volume: Float,
    ) : ConnectCommand

    /** Plays the track at this absolute index of the target's queue. */
    data class PlayIndex(
        val index: Int,
    ) : ConnectCommand

    data object ToggleShuffle : ConnectCommand

    data object ToggleRepeat : ConnectCommand
}
