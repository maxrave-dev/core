package com.maxrave.data.player

import com.maxrave.domain.mediaservice.player.RemoteKind
import com.maxrave.domain.mediaservice.player.RemoteMedia
import com.maxrave.domain.mediaservice.player.RemoteOutputs
import com.maxrave.domain.mediaservice.player.RemoteRenderer
import com.maxrave.domain.mediaservice.player.RemoteStatus
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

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

/**
 * The Swift Google Cast session as a [RemoteRenderer], so the player follows Google Cast and the LAN
 * receivers through the same [RemoteOutputs.active]. Google plays the stream URL the player resolves.
 */
class GoogleCastRemoteRenderer(
    override val name: String,
    private val remote: IosCastRemote,
) : RemoteRenderer {
    override val id = "google:$name"
    override val kind = RemoteKind.GOOGLE_CAST
    private val _status = MutableStateFlow(RemoteStatus())
    override val status: StateFlow<RemoteStatus> = _status

    fun report(status: IosCastStatus) {
        _status.value = RemoteStatus(status.playing, status.buffering, status.positionMs, status.durationMs, status.finished)
    }

    override suspend fun load(
        media: RemoteMedia,
        positionMs: Long,
        autoplay: Boolean,
    ) {
        remote.load(
            url = checkNotNull(media.url),
            contentType = media.contentType ?: "audio/mp4",
            title = media.title,
            artist = media.artist,
            artworkUrl = media.artworkUrl,
            positionMs = positionMs,
            autoplay = autoplay,
        )
    }

    override suspend fun play() = remote.play()

    override suspend fun pause() = remote.pause()

    override suspend fun seek(positionMs: Long) = remote.seek(positionMs)

    override suspend fun stop() = remote.disconnect()
}
