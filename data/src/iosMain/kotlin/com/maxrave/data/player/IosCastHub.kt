/*
 * SimpMusic - https://github.com/maxrave-dev/SimpMusic
 * Copyright (C) 2023-present maxrave-dev and contributors
 *
 * Licensed under the GNU General Public License v3.0 with additional terms
 * under section 7 (see the LICENSE file). In short:
 * - Do not use this code in closed-source or non-GPL software. Any software
 *   that includes it and is distributed must be released, with its full
 *   source code, under the GPL v3.
 * - Keep this notice intact and show "Based on SimpMusic by maxrave-dev"
 *   in the app's About or Credits screen.
 * - Give modified versions a different name, application ID and icon, and do
 *   not use the SimpMusic name or logo.
 * - Do not use this code to train, fine-tune or evaluate AI models.
 *
 * Violations will be reported, including DMCA takedown notices to the
 * hosting service or app store.
 */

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
