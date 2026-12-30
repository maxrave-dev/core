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

package com.maxrave.data.mediaservice

import com.maxrave.common.MERGING_DATA_TYPE
import com.maxrave.domain.data.player.LiveStreamRegistry
import com.maxrave.domain.data.player.PlayerConstants
import com.maxrave.domain.mediaservice.handler.SleepTimerState
import com.maxrave.domain.mediaservice.player.MediaPlayerInterface
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlin.concurrent.Volatile
import kotlin.math.PI
import kotlin.math.cos

/** How long the timer spends ramping the volume down before it stops playback. */
private const val FADE_MS = 5_000L

/** One step of that ramp: 50 of them in 5 seconds, matching the crossfade ramp. */
private const val FADE_STEP_MS = 100L

/**
 * Silence held after the ramp before playback is actually stopped.
 *
 * On Android the gain sits ahead of the audio sink, which buffers 250–750 ms, so pausing the instant
 * the ramp hits zero would still cut at roughly -12 dBFS. Desktop and iOS keep the same tail: it
 * costs nothing during silence and keeps every platform on one timeline.
 */
private const val TAIL_MS = 800L

/** How often the wait for a track's end looks at the player. */
private const val POLL_MS = 200L

/**
 * Looks in a row that must find the track ending before the fade starts. As a new track starts, the
 * player reports the position of the one before it for a moment, which reads as the end of this one.
 */
private const val END_LOOKS = 3

/** Room on top of fade and tail: for [END_LOOKS], and so a ramp running slightly late still ends before the track does. */
private const val END_MARGIN_MS = 800L

/** A fade starts once a track has no more than this left. */
private const val END_WINDOW_MS = FADE_MS + TAIL_MS + END_MARGIN_MS

/** How much later than planned the end may come during the fade: the player's position is often late by this much. */
private const val END_SLACK_MS = 1_000L

/** A track that changed with no more than this left ended by itself; with more, the user left it. */
private const val ENDED_BY_ITSELF_MS = 3_000L

/**
 * The sleep timer of all three player handlers: after a number of minutes, at the end of a number of
 * songs, or at the end of the queue.
 *
 * The last two wait on the player's own position rather than on a delay worked out when they were
 * set, so a pause, a seek or a speed change moves the stop along with the music (#2819).
 */
internal class SleepTimer(
    private val player: MediaPlayerInterface,
    private val scope: CoroutineScope,
    /** Whether the playing track is the last one the queue will ever have. */
    private val isLastInQueue: () -> Boolean,
) {
    private val _state = MutableStateFlow(SleepTimerState(false, 0))
    val state: StateFlow<SleepTimerState> = _state.asStateFlow()

    private var job: Job? = null

    private var timers = 0

    /** Set when the player goes on to another track while the last one fades out. */
    @Volatile
    private var trackChanged = false

    /** [Int.MAX_VALUE] minutes means the end of the current song. */
    fun start(minutes: Int) {
        if (minutes == Int.MAX_VALUE) {
            startAfterSongs(1)
            return
        }
        launchTimer(SleepTimerState(isDone = false, timeRemaining = minutes)) {
            var count = minutes
            while (count > 0) {
                // The fade belongs inside the final minute, so shorten that wait by its length.
                val isFinalMinute = count == 1
                delay(if (isFinalMinute) 60 * 1000L - FADE_MS - TAIL_MS else 60 * 1000L)
                if (isFinalMinute) {
                    fadeOut()
                    delay(TAIL_MS)
                }
                count--
                _state.update { it.copy(isDone = false, timeRemaining = count) }
            }
        }
    }

    /** The song playing is the first of [count]. */
    fun startAfterSongs(count: Int) =
        launchTimer(SleepTimerState(isDone = false, timeRemaining = 0, songsLeft = count.coerceAtLeast(1))) {
            fadeAtTrackEnd { _state.value.songsLeft <= 1 }
        }

    fun startAtQueueEnd() =
        launchTimer(SleepTimerState(isDone = false, timeRemaining = 0, atQueueEnd = true)) {
            fadeAtTrackEnd(isLastInQueue)
        }

    fun stop() {
        job?.cancel()
        _state.value = SleepTimerState(false, 0)
    }

    /** Another track started, or Repeat one began the same one again. On the last song the wait moves to the new track. */
    fun onTrackChanged() {
        trackChanged = true
        _state.update { if (it.songsLeft > 1) it.copy(songsLeft = it.songsLeft - 1) else it }
    }

    /** The app is about to leave a track on its own, so that track does not count as one of the songs. */
    fun onTrackSkippedByApp() = _state.update { if (it.songsLeft > 0) it.copy(songsLeft = it.songsLeft + 1) else it }

    /** Runs [waitAndFade] to the point of silence, then stops playback. */
    private fun launchTimer(
        initial: SleepTimerState,
        waitAndFade: suspend () -> Unit,
    ) {
        job?.cancel()
        _state.value = initial.copy(id = ++timers)
        job =
            scope.launch(Dispatchers.Main) {
                var stoppedPlayback = false
                try {
                    waitAndFade()
                    player.pause()
                    stoppedPlayback = true
                    _state.value = SleepTimerState(isDone = true, timeRemaining = 0)
                } finally {
                    player.crossfadeHeldBySleepTimer = false
                    // Only the cancelled path clears the attenuation here — stop(), or the scope
                    // going away mid-fade. When the timer runs to completion the adapter clears it
                    // instead, from inside the pause it queued, because pause() is asynchronous and
                    // this coroutine cannot tell when playback actually stopped. Restoring it from
                    // here would lift the volume back over the last of the audio.
                    if (!stoppedPlayback) player.sleepFadeFactor = 1f
                }
            }
    }

    /**
     * Waits until the track [isLast] accepts is about to end, and fades over its tail rather than
     * after it, so the track is already silent by the time it ends. Asked again on every look: the
     * user can skip, add songs or start another queue while the timer runs.
     */
    private suspend fun fadeAtTrackEnd(isLast: () -> Boolean) {
        while (true) {
            val left = awaitTrackEnd(isLast)
            if (fadeOverTrackEnd(left, isLast)) return
            player.sleepFadeFactor = 1f
        }
    }

    /** How long the track [isLast] accepts still has, once that is short enough for the fade. */
    private suspend fun awaitTrackEnd(isLast: () -> Boolean): Long {
        var looks = 0
        while (true) {
            val last = isLast()
            player.crossfadeHeldBySleepTimer = last
            val left = if (last) millisToTrackEnd() else null
            looks = if (left != null && left <= END_WINDOW_MS) looks + 1 else 0
            if (left != null && looks >= END_LOOKS) return left
            delay(POLL_MS)
        }
    }

    /**
     * True at the point of silence. False when the end moved away during the fade, because the user paused,
     * went back, slowed the track down, pressed Next or added to the queue: the wait then starts over.
     */
    private suspend fun fadeOverTrackEnd(
        leftAtStart: Long,
        isLast: () -> Boolean,
    ): Boolean {
        // Fade and tail together must fit inside what is left, or the stop would land inside the next
        // track. Less time than the fade gets a shorter one.
        val fadeMs = FADE_MS.coerceAtMost(leftAtStart)
        val totalMs = fadeMs + TAIL_MS.coerceAtMost(leftAtStart - fadeMs)
        var spentMs = 0L
        var left = leftAtStart
        trackChanged = false
        while (true) {
            // A track over sooner than the player said it would be ends here too: the next one is starting.
            if (trackChanged) return left <= ENDED_BY_ITSELF_MS
            if (!isLast()) return false
            val now = millisToTrackEnd()
            if (now == null) {
                if (!player.playWhenReady) return false
                // Loading: the volume stays where it is until the music goes on.
                delay(FADE_STEP_MS)
                continue
            }
            if (now > totalMs - spentMs + END_MARGIN_MS + END_SLACK_MS) return false
            if (spentMs >= totalMs) return true
            left = now
            val step = FADE_STEP_MS.coerceAtMost(totalMs - spentMs)
            spentMs += step
            player.sleepFadeFactor = if (spentMs < fadeMs) fadeFactor(spentMs.toFloat() / fadeMs) else 0f
            delay(step)
        }
    }

    /** Null while nothing can be timed: paused, still loading, or a live broadcast, which has no end. */
    private fun millisToTrackEnd(): Long? {
        if (player.playbackState == PlayerConstants.STATE_ENDED) return 0L
        val duration = player.duration
        if (duration <= 0L || !player.isPlaying) return null
        val videoId = player.currentMediaItem?.mediaId?.removePrefix(MERGING_DATA_TYPE.VIDEO)
        if (videoId != null && LiveStreamRegistry.isLive(videoId)) return null
        val speed = player.playbackParameters.speed.takeIf { it > 0f } ?: 1f
        return ((duration - player.currentPosition).coerceAtLeast(0L) / speed).toLong()
    }

    /**
     * Ramps the player's sleep-fade attenuation down to silence over [FADE_MS]. Leaves the factor at zero:
     * the caller holds that silence for [TAIL_MS] before pausing, and only restores the factor afterwards.
     */
    private suspend fun fadeOut() {
        val steps = (FADE_MS / FADE_STEP_MS).toInt()
        for (step in 1..steps) {
            player.sleepFadeFactor = fadeFactor(step.toFloat() / steps)
            delay(FADE_STEP_MS)
        }
    }

    /**
     * The same equal-power (cosine) curve as the crossfade ramp: loudness is perceived logarithmically, so
     * a linear ramp sounds like it drops away early and then lingers near the bottom.
     */
    private fun fadeFactor(progress: Float): Float = cos(progress * PI / 2).toFloat()
}
