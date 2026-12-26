package com.maxrave.data.connect

import com.maxrave.domain.data.model.browse.album.Track
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * What devices say to each other, sealed with the group key before it reaches the relay.
 *
 * Kept small on purpose: the relay caps a frame at 64 KB, so the state carries a window of the
 * queue, and a handoff at most [ConnectWire.HANDOFF_MAX_TRACKS] full tracks.
 */
@Serializable
internal sealed interface ConnectWire {
    /** A device describing itself. Sent on every change, on request and as a heartbeat. */
    @Serializable
    @SerialName("state")
    data class State(
        val name: String,
        val platform: String,
        val playing: Boolean,
        val track: WireTrack? = null,
        val positionMs: Long = 0,
        val durationMs: Long = 0,
        /** Sender's epoch clock when [positionMs] was read. */
        val sentAt: Long = 0,
        val volume: Float? = null,
        val shuffle: Boolean = false,
        val repeat: Int = 0,
        val queue: List<WireTrack> = emptyList(),
        val queueOffset: Int = 0,
        val queueIndex: Int = 0,
    ) : ConnectWire

    /** "Tell me about yourself": answered with a [State] to the sender. */
    @Serializable
    @SerialName("query")
    data object Query : ConnectWire

    @Serializable
    @SerialName("cmd")
    data class Command(
        val action: String,
        val number: Long = 0,
        val level: Float = 0f,
    ) : ConnectWire

    /** Sent to the device that is playing: hand your playback to [target]. */
    @Serializable
    @SerialName("transfer_to")
    data class TransferTo(
        val target: String,
    ) : ConnectWire

    /** Sent by the device giving its playback away, to the one taking it. */
    @Serializable
    @SerialName("handoff")
    data class Handoff(
        val tracks: List<Track>,
        val index: Int,
        val positionMs: Long,
        val playing: Boolean,
        val sentAt: Long,
        val playlistName: String? = null,
        val playlistId: String? = null,
        /** A [com.maxrave.domain.mediaservice.handler.PlaylistType] name. */
        val playlistType: String? = null,
        val continuation: String? = null,
        /** How the receiver loads it, one of Config's *_CLICK: a song click starts its radio. */
        val loadType: String? = null,
    ) : ConnectWire

    /** Leaving the group: forget me now rather than when the socket times out. */
    @Serializable
    @SerialName("bye")
    data object Bye : ConnectWire

    companion object {
        const val PLAY = "play"
        const val PAUSE = "pause"
        const val NEXT = "next"
        const val PREVIOUS = "previous"
        const val SEEK = "seek"
        const val VOLUME = "volume"
        const val PLAY_INDEX = "play_index"
        const val SHUFFLE = "shuffle"
        const val REPEAT = "repeat"

        const val STATE_QUEUE_BEFORE = 10
        const val STATE_QUEUE_SIZE = 50
        const val HANDOFF_TRACKS_BEFORE = 20
        const val HANDOFF_MAX_TRACKS = 80

        val json =
            Json {
                ignoreUnknownKeys = true
                encodeDefaults = false
                classDiscriminator = "type"
            }

        fun encode(message: ConnectWire): ByteArray = json.encodeToString(serializer(), message).encodeToByteArray()

        fun decode(bytes: ByteArray): ConnectWire? = runCatching { json.decodeFromString(serializer(), bytes.decodeToString()) }.getOrNull()
    }
}

@Serializable
internal data class WireTrack(
    val id: String,
    val title: String,
    val artist: String = "",
    val thumbnail: String? = null,
    val durationMs: Long = 0,
)
