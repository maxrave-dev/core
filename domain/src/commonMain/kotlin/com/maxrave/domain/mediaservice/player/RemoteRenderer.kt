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

package com.maxrave.domain.mediaservice.player

import com.maxrave.domain.data.player.GenericMediaItem
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

enum class RemoteKind {
    GOOGLE_CAST,
    DLNA,
    SONOS,
    FCAST,
    ;

    val isLan: Boolean get() = this != GOOGLE_CAST
}

/** The receiver's own playback, as it reports it. */
data class RemoteStatus(
    val playing: Boolean = false,
    val buffering: Boolean = false,
    val positionMs: Long = 0,
    val durationMs: Long = 0,
    /** The track played to its end on the receiver; the app moves the queue on. */
    val finished: Boolean = false,
    /** Set when the receiver can no longer be driven (gone, refused, incompatible). */
    val error: String? = null,
)

/**
 * What to play on a receiver. LAN receivers resolve [videoId] themselves (an AAC stream behind the
 * session's own proxy); Google Cast plays [url], resolved by the player as it always has.
 */
data class RemoteMedia(
    val videoId: String,
    val title: String,
    val artist: String,
    val artworkUrl: String?,
    val durationMs: Long,
    val url: String? = null,
    val contentType: String? = null,
)

fun GenericMediaItem.toRemoteMedia(
    url: String? = null,
    contentType: String? = null,
) = RemoteMedia(
    videoId = mediaId,
    title = metadata.title.orEmpty(),
    artist = metadata.artist.orEmpty(),
    artworkUrl = metadata.artworkUri,
    durationMs = 0L,
    url = url,
    contentType = contentType,
)

/** A receiver the queue plays on instead of this device: Google Cast, DLNA, Sonos or FCast. */
interface RemoteRenderer {
    val id: String
    val name: String
    val kind: RemoteKind
    val status: StateFlow<RemoteStatus>

    /** True when a failed handoff should restore playback on the local device. */
    val resumeLocalOnError: Boolean get() = false

    /** Loads [media]; with [autoplay] false the receiver is left paused where it can (not FCast v3). */
    suspend fun load(
        media: RemoteMedia,
        positionMs: Long,
        autoplay: Boolean,
    )

    suspend fun play()

    suspend fun pause()

    suspend fun seek(positionMs: Long)

    /** Stops playback on the receiver and closes the session. */
    suspend fun stop()
}

data class RemoteDevice(
    val id: String,
    val name: String,
    val kind: RemoteKind,
    val connected: Boolean,
)

/**
 * The one place the players read which receiver, if any, the queue plays on. Only the output
 * switcher writes [active]; LAN discovery writes [lanDevices].
 */
object RemoteOutputs {
    val active = MutableStateFlow<RemoteRenderer?>(null)
    val lanDevices = MutableStateFlow<List<RemoteDevice>>(emptyList())

    // An ended session can require the queue to come back paused.
    @kotlin.concurrent.Volatile
    var handBackPaused: Boolean = false

    /** Why a LAN session ended on its own; the app shows it as a toast. */
    val failures = MutableSharedFlow<CastFailure>(extraBufferCapacity = 4)
}

enum class CastFailure {
    /** The track has no AAC rendition a receiver can play: it keeps playing on this device. */
    NO_COMPATIBLE_STREAM,

    /** The receiver stopped answering or refused the track. */
    UNREACHABLE,

    /** An FCast receiver that only speaks v4 closed the connection. */
    INCOMPATIBLE,

    /** iOS: the app was in the background too long to keep serving the receiver. */
    ENDED_IN_BACKGROUND,
}

/**
 * Moves playback between this device, Google Cast and the LAN receivers, carrying the track, the
 * position and play or pause across. Every output choice in the UI goes through it.
 */
interface OutputSwitcher {
    /** LAN receivers are looked for while at least one caller wants it (the output sheet is open). */
    fun startDiscovery()

    fun stopDiscovery()

    /** Looks for LAN receivers once, beside whatever [startDiscovery] has under way, and ends when that is through. */
    suspend fun look()

    /** Plays on the LAN receiver [deviceId]; false when it could not take over (playback stays here). */
    suspend fun connectLan(deviceId: String): Boolean

    /** Back to this device (from a LAN receiver; Google Cast keeps its own route). */
    suspend fun disconnectLan()

    /**
     * From the output sheet, in the switcher's own scope so closing the sheet cannot cancel it. With
     * [leaveGoogle] (a Google Cast session is on), the track, position and play state are saved and
     * Google Cast paused, the session ended through its usual route, and the LAN receiver then takes the
     * track from this device and plays it if it was playing.
     */
    fun switchToLan(
        deviceId: String,
        leaveGoogle: (() -> Unit)?,
    )
}
