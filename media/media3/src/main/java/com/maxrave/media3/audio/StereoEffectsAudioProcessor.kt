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

package com.maxrave.media3.audio

import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.BaseAudioProcessor
import androidx.media3.common.util.UnstableApi
import com.maxrave.domain.data.player.AudioEffects
import com.maxrave.domain.data.player.EffectStage
import com.maxrave.domain.data.player.StereoEffectKernel
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Crossfeed, night mode, chorus/flanger, distortion and mono/balance. The arithmetic is
 * [StereoEffectKernel]'s, which iOS runs too and desktop renders into mpv's filters.
 *
 * Three of these sit in each player's chain, one per [stage], and copy the audio straight through while
 * their stage has nothing on. The effects are read afresh on every buffer, as the equalizer's are. One
 * and two channels only; anything wider passes untouched.
 */
@UnstableApi
class StereoEffectsAudioProcessor(
    private val stage: EffectStage,
    private val effects: () -> AudioEffects,
) : BaseAudioProcessor() {
    private val kernel = StereoEffectKernel(stage)

    // Where this run of input began and how much of it has come: the next run starts here if it goes on.
    private var startUs = 0L
    private var framesIn = 0L

    /**
     * Answers the format only. Media3 configures the next stream while the last one is still draining, so
     * the kernel is touched in [onFlush], once the new format is the one in force.
     */
    override fun onConfigure(inputAudioFormat: AudioProcessor.AudioFormat): AudioProcessor.AudioFormat =
        when {
            inputAudioFormat.channelCount !in 1..2 ||
                (inputAudioFormat.encoding != C.ENCODING_PCM_16BIT && inputAudioFormat.encoding != C.ENCODING_PCM_FLOAT)
            -> AudioProcessor.AudioFormat.NOT_SET
            // Balance needs two sides even for a one-channel track. Always, not only while it is on:
            // a format cannot change in the middle of a track.
            stage == EffectStage.OUTPUT && inputAudioFormat.channelCount == 1 ->
                AudioProcessor.AudioFormat(inputAudioFormat.sampleRate, 2, inputAudioFormat.encoding)
            else -> inputAudioFormat
        }

    /**
     * Media3 flushes the whole pipeline on a seek and also on every speed or pitch change, which AutoMix
     * makes about a dozen of during one fade. The audio carries on through those, and so do the
     * histories: dropping them would let night mode's gain jump and the flanger go dry mid-song. Only a
     * start somewhere else clears them. Not asked of the [EffectStage.OUTPUT] stage, which keeps nothing
     * and sits after the speed change, where frames no longer measure media time.
     */
    override fun onFlush(streamMetadata: AudioProcessor.StreamMetadata) {
        val sampleRate = inputAudioFormat.sampleRate
        if (sampleRate > 0) {
            val expectedUs = startUs + framesIn * C.MICROS_PER_SECOND / sampleRate
            val rebuilt = kernel.configure(sampleRate, inputAudioFormat.channelCount)
            if (!rebuilt && abs(streamMetadata.positionOffsetUs - expectedUs) > SAME_PLACE_US) kernel.flush()
        }
        startUs = streamMetadata.positionOffsetUs
        framesIn = 0
    }

    override fun onReset() {
        kernel.flush()
        startUs = 0
        framesIn = 0
    }

    override fun queueInput(inputBuffer: ByteBuffer) {
        val remaining = inputBuffer.remaining()
        if (remaining == 0) return
        framesIn += remaining / inputAudioFormat.bytesPerFrame
        val stereoIn = inputAudioFormat.channelCount == 2
        val stereoOut = outputAudioFormat.channelCount == 2
        val output = replaceOutputBuffer(if (stereoOut && !stereoIn) remaining * 2 else remaining).order(ByteOrder.nativeOrder())
        kernel.sync(effects())
        if (kernel.isBypassed && stereoIn == stereoOut) {
            output.put(inputBuffer)
            output.flip()
            return
        }

        inputBuffer.order(ByteOrder.nativeOrder())
        val float = inputAudioFormat.encoding == C.ENCODING_PCM_FLOAT
        while (inputBuffer.remaining() >= inputAudioFormat.bytesPerFrame) {
            val left = inputBuffer.sample(float)
            kernel.process(left, if (stereoIn) inputBuffer.sample(float) else left)
            output.putSample(kernel.left, float)
            if (stereoOut) output.putSample(kernel.right, float)
        }
        // Buffers hold whole frames, so nothing is left; a byte left behind would be offered again forever.
        inputBuffer.position(inputBuffer.limit())
        output.flip()
    }

    private fun ByteBuffer.sample(float: Boolean): Double = if (float) getFloat().toDouble() else getShort() / 32768.0

    private fun ByteBuffer.putSample(
        value: Double,
        float: Boolean,
    ) {
        if (float) putFloat(value.toFloat()) else putShort((value * 32768).roundToInt().coerceIn(-32768, 32767).toShort())
    }

    private companion object {
        /** A run starting this close to where the last one ended is the same audio going on. */
        const val SAME_PLACE_US = 100_000L
    }
}
