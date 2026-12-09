package com.maxrave.data.player

import kotlinx.coroutines.flow.MutableStateFlow

/**
 * The Cast receiver the player drives on iOS. GoogleCast is a Swift/ObjC SDK, so the app implements
 * this in Swift and hands it over at launch; the player only ever talks to this interface.
 */
interface IosCastRemote {
    fun startDiscovery()

    fun stopDiscovery()

    fun connect(id: String)

    fun disconnect()

    fun load(
        url: String,
        contentType: String,
        title: String,
        artist: String,
        artworkUrl: String?,
        positionMs: Long,
        autoplay: Boolean,
    )

    fun play()

    fun pause()

    fun seek(positionMs: Long)
}

data class IosCastDevice(
    val id: String,
    val name: String,
    val connected: Boolean,
)

/** The receiver's own playback, as its media status reports it. */
data class IosCastStatus(
    val playing: Boolean = false,
    val buffering: Boolean = false,
    val positionMs: Long = 0,
    val durationMs: Long = 0,
    val finished: Boolean = false,
)

/** Where the Swift bridge reports devices, the session and the receiver's status. */
object IosCastHub {
    var remote: IosCastRemote? = null
    val devices = MutableStateFlow<List<IosCastDevice>>(emptyList())

    /** The connected receiver's name, or null while playing on this device. */
    val session = MutableStateFlow<String?>(null)
    val status = MutableStateFlow(IosCastStatus())
}
