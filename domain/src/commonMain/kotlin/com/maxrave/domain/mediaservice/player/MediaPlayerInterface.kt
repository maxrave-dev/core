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

import com.maxrave.domain.data.player.AudioEffects
import com.maxrave.domain.data.player.AudioOutput
import com.maxrave.domain.data.player.EightDEffect
import com.maxrave.domain.data.player.GenericMediaItem
import com.maxrave.domain.data.player.GenericPlaybackParameters
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** How many waveform bars [MediaPlayerInterface.loadWaveform] returns per second of audio. */
const val WAVEFORM_BARS_PER_SECOND = 1.25f

/**
 * [rows] in play order. [current] is the playing row or the one a fade already picked:
 * what an edit counts from. [busy] holds the row really playing and the one a running fade
 * is leaving. [playlist] is the order without shuffle.
 */
class QueueState(
    val rows: List<GenericMediaItem>,
    val current: Int,
    val busy: Set<Long>,
    val playlist: List<GenericMediaItem>,
    val isShuffled: Boolean,
)

/** The rows to keep, in play order. [playlist] is the playlist's own order when the edit changes it as well. */
class QueueEdit(
    val rows: List<GenericMediaItem>,
    val playlist: List<GenericMediaItem>? = null,
)

/**
 * Abstract interface for media player implementations
 */
interface MediaPlayerInterface {
    // Playback control
    fun play()

    fun pause()

    fun stop()

    fun seekTo(positionMs: Long)

    /** Seeks to the row at [mediaItemIndex] now, wherever it stands when the player gets to it. */
    fun seekTo(
        mediaItemIndex: Int,
        positionMs: Long,
    )

    fun seekBack()

    fun seekForward()

    fun seekToNext()

    fun seekToPrevious()

    /**
     * Always advances to the previous media item, regardless of the current playback
     * position. This is the version used by UI affordances that should NOT exhibit
     * the "tap once to restart, tap again to go back" behaviour of [seekToPrevious]
     * (e.g. swiping the artwork pager). Implementations must skip the 3-second
     * "seek to start" threshold and go straight to the previous track.
     */
    fun seekToPreviousMediaItem()

    fun prepare()

    // Media item management
    fun setMediaItem(mediaItem: GenericMediaItem)

    fun addMediaItem(mediaItem: GenericMediaItem)

    fun removeMediaItem(index: Int)

    /**
     * Removes `[fromIndex, toIndex)` of already-played tracks as ONE operation: one timeline
     * notification, one precache pass. Removing the same range one item at a time is what makes a
     * queue trim as expensive as the batch append in #2504.
     *
     * The removal runs later, on the player's own thread, and may be refused there. [onRemoved] is
     * how the caller learns what actually happened: it is called exactly once, on that thread, with
     * the ids that were removed — or an empty list when nothing was. It runs INSIDE the removal,
     * before anything else can touch the playlist, so a caller mirroring the queue can cut its copy
     * in the same step. Guessing the outcome from later timeline events does not work: on Desktop
     * those arrive queued, carrying snapshots from before the removal.
     *
     * The default refuses; only implementations that can keep that promise remove anything.
     */
    fun removeMediaItems(
        fromIndex: Int,
        toIndex: Int,
        onRemoved: (removedIds: List<String>) -> Unit,
    ) {
        onRemoved(emptyList())
    }

    fun moveMediaItem(
        fromIndex: Int,
        toIndex: Int,
    )

    /**
     * Rewrites the queue in one step on the player's own thread. [edit] returns what to keep, or null
     * to leave the queue alone. An answer without the playing row is refused. [onDone] hears back
     * exactly once: true in the same step when taken, false when declined, refused, empty or released.
     */
    fun editQueue(
        edit: (QueueState) -> QueueEdit?,
        onDone: (edited: Boolean) -> Unit = {},
    ) = onDone(false)

    /** Starts the picked row and applies [com.maxrave.domain.mediaservice.handler.QueueRules.play]. Nothing when it has left. */
    fun playRow(rowId: Long) {}

    fun clearMediaItems()

    fun replaceMediaItem(
        index: Int,
        mediaItem: GenericMediaItem,
    )

    fun getMediaItemAt(index: Int): GenericMediaItem?

    fun getCurrentMediaTimeLine(): List<GenericMediaItem>

    fun getUnshuffledIndex(shuffledIndex: Int): Int

    // Playback state properties
    val isPlaying: Boolean
    val currentPosition: Long
    val duration: Long

    /** How often the position is worth reading. A second on the watch, where every tick wakes the CPU. */
    val positionIntervalMs: Long get() = 50L
    val bufferedPosition: Long
    val bufferedPercentage: Int
    val currentMediaItem: GenericMediaItem?
    val currentMediaItemIndex: Int
    val mediaItemCount: Int
    val contentPosition: Long
    val playbackState: Int

    // Navigation
    fun hasNextMediaItem(): Boolean

    fun hasPreviousMediaItem(): Boolean

    // Playback modes
    var shuffleModeEnabled: Boolean
    var repeatMode: Int
    var playWhenReady: Boolean
    var playbackParameters: GenericPlaybackParameters

    // Audio settings
    val audioSessionId: Int
    var volume: Float

    /**
     * Attenuation applied on top of [volume] while the sleep timer fades playback out,
     * in `0f..1f` — `1f` meaning no attenuation.
     *
     * Deliberately separate from [volume]: that one is the *user's* level, and it is
     * reported back through [MediaPlayerListener.onVolumeChanged], so ramping it would
     * drag the volume slider down in the UI and — if the process died mid-fade — leave
     * the user with a silent app. Same reasoning as the ducking factor applied on audio
     * focus loss: every owner keeps its own gain, and they are only multiplied together
     * at the point the value reaches a player.
     */
    var sleepFadeFactor: Float

    /**
     * Suppresses crossfade without touching the user's setting.
     *
     * Listen Together needs every device in a room to change track at the same instant; a fade
     * overlaps two tracks for seconds and drifts the room apart. Overwriting `crossfadeEnabled` in
     * DataStore instead would lose the user's real preference if the process died mid-room.
     */
    var crossfadeSuppressed: Boolean

    /**
     * Holds crossfade off while the sleep timer waits for the end of the track playing: a fade would
     * bring the next one in, for up to 45 seconds with AutoMix, ahead of the stop. A flag of its own,
     * because Listen Together writes [crossfadeSuppressed] whenever a room opens or closes.
     */
    var crossfadeHeldBySleepTimer: Boolean
        get() = false
        set(value) {}

    /** The watch only: while its app waits for an update nothing starts, whoever asks (a headset, the system's controls). */
    var playbackLocked: Boolean
        get() = false
        set(value) {}

    /**
     * `mediaId`s of the tracks that came from the album currently loaded in the queue, or empty
     * when the queue is not an album.
     *
     * Playback uses it to leave the transitions *inside* an album alone while still crossfading at
     * its edges — the last album track into the first radio track that endless queue appended, for
     * instance. A set of ids rather than a count because shuffle reorders the queue, radio included,
     * so position tells you nothing about which tracks belonged to the album.
     */
    var albumTrackIds: Set<String>
    var skipSilenceEnabled: Boolean

    /**
     * Apply a ten-band equalizer, in dB per band plus a preamp.
     *
     * Bands are the ISO octave centres 31 Hz to 16 kHz, the spacing AutoEq profiles are published
     * at. A shorter list leaves the remaining bands flat; a longer one is truncated.
     *
     * [preampDb] is normally negative and is what keeps a boosted curve from clipping — the sum of
     * several boosted bands can exceed full scale long before any single band looks extreme.
     *
     * Default no-op so a backend without an equalizer simply ignores it rather than every
     * implementation having to carry an empty override.
     */
    fun setEqualizer(
        bandsDb: List<Float>,
        preampDb: Float,
    ) = Unit

    /**
     * Apply the audio effects, or remove them.
     *
     * A `null` member of [effects] means that effect is off, and [AudioEffects.NONE] removes them all —
     * the distinction matters because a backend can then drop the filter out of its chain entirely
     * rather than run a no-op convolution over every buffer.
     *
     * Both backends quote the same numbers, which is the whole point of [AudioEffects] living in
     * `core/domain` rather than beside either implementation: Android samples the
     * value per buffer from one instance per player, while desktop re-applies it to each mpv handle
     * as that handle is created. Callers therefore pass a *fresh* object on every change and never
     * mutate one they already handed over — both sides decide "has this changed?" by identity.
     *
     * Default no-op so a backend without effects simply ignores it, matching [setEqualizer].
     */
    fun setAudioEffects(effects: AudioEffects) = Unit

    /** Independent of EQ/echo/reverb. Null bypasses 8D without changing its saved controls. */
    fun setEightD(effect: EightDEffect?) = Unit

    /** A rejected native filter disables only the 8D controls, never the rest of playback. */
    val eightDAvailable: StateFlow<Boolean>
        get() = NO_EIGHT_D

    /**
     * The outputs this player can render into right now, with the one the sound is leaving by
     * marked [AudioOutput.isActive].
     *
     * Empty on a backend that cannot list its outputs, which hides the list rather than showing one
     * meaningless entry.
     */
    val audioOutputs: StateFlow<List<AudioOutput>>
        get() = NO_AUDIO_OUTPUTS

    /**
     * The output the sound is really leaving by, as the backend confirmed it: what an equalizer curve of
     * its own hangs on. Null until one is known, which can take until playback starts. Unlike the active
     * entry of [audioOutputs] it is never a guess.
     */
    val activeOutput: StateFlow<AudioOutput?>
        get() = NO_ACTIVE_OUTPUT

    /**
     * The [AudioOutput.key] of the output in use, asked for now, or null when that cannot be told. For one who
     * needs it once: [activeOutput] takes a while to know, and rests while the app is hidden and silent.
     */
    suspend fun readOutputKey(): String? = null

    /**
     * Whether the computer's own output is muted or turned all the way down, for "Pause when muted"; null when
     * that cannot be told. Nothing reports a change, so the caller asks again. Only Desktop answers: the Android
     * and iOS handlers read the device volume themselves.
     */
    suspend fun readSystemOutputMuted(): Boolean? = null

    /**
     * Route playback to the output with [id], or back to the system's own choice when [id] is null.
     *
     * This routes THIS player, not the whole device: a call keeps ringing on the speaker and other
     * apps stay where they were, which is what separates it from the system output switcher. It
     * applies to every player the backend runs — both halves of a crossfade and every precached
     * handle — so a track change cannot slip back to the previous output. An id that is no longer
     * present is ignored.
     *
     * Default no-op, matching [setEqualizer].
     */
    fun selectAudioOutput(id: String?) = Unit

    /**
     * Re-read [audioOutputs] now. Devices coming and going are picked up on their own; this is for
     * the rest — the system's own route changing while every device stays connected, or a backend
     * that can only ask a live player what it sees. Called when the output list is opened.
     */
    fun refreshAudioOutputs() = Unit

    /** [audioOutputs] read again and waited for, or null when the backend cannot tell right now. */
    suspend fun currentAudioOutputs(): List<AudioOutput>? = audioOutputs.value

    /**
     * How hard [mediaId]'s bass hits at [positionMs], 0..1, for the lyrics background's pulse (see
     * [BassEnvelope]). 0 when this backend measures nothing (the default), or has not reached that part of
     * the track yet. Cheap enough to ask every frame, and never starts work the caller waits on.
     */
    fun bassPulse(
        mediaId: String,
        positionMs: Long,
    ): Float = 0f

    /**
     * How loud each band of [mediaId] is at [positionMs], from the bass up and each 0..1, for the bars beside the
     * song playing (see [MusicLevels]). Null when this backend measures nothing (the default), or has not reached
     * that part of the track yet. Cheap enough to ask every frame, and never starts work the caller waits on.
     */
    fun musicLevels(
        mediaId: String,
        positionMs: Long,
    ): FloatArray? = null

    /**
     * The loudness outline of [mediaId]'s audio for the SoundCloud style's waveform: one value per
     * 1 / [WAVEFORM_BARS_PER_SECOND] seconds of the track, each 0..1 against the track's loudest
     * moment. Null when this backend cannot produce one (the default) or the audio could not be read.
     *
     * [onProgress] receives immutable snapshots as decoded audio becomes available. Zero slots mark
     * undecoded ranges, e.g. after a seek. Android observes the active player's PCM until cancelled;
     * a completed disk cache can return immediately. Desktop can return its completed measurement.
     * Partial previews must not be saved as completed waveforms. Callbacks stop before return.
     */
    suspend fun loadWaveform(
        mediaId: String,
        onProgress: (FloatArray) -> Unit = {},
    ): FloatArray? = null

    // Listener management
    fun addListener(listener: MediaPlayerListener)

    fun removeListener(listener: MediaPlayerListener)

    // Release resources
    fun release()
}

// What a backend that cannot list its outputs reports: nothing, and never anything else.
private val NO_AUDIO_OUTPUTS: StateFlow<List<AudioOutput>> = MutableStateFlow(emptyList())
private val NO_ACTIVE_OUTPUT: StateFlow<AudioOutput?> = MutableStateFlow(null)
private val NO_EIGHT_D: StateFlow<Boolean> = MutableStateFlow(false)
