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
import com.maxrave.domain.data.player.EightDOrbit
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.roundToInt

/** Playback-only stereo DSP. It neither downloads audio nor touches the waveform/AutoMix readers. */
@UnstableApi
class EightDAudioProcessor(orbit: EightDOrbit) : BaseAudioProcessor() {
    private val kernel = EightDKernel(orbit)

    override fun onConfigure(inputAudioFormat: AudioProcessor.AudioFormat): AudioProcessor.AudioFormat =
        if (inputAudioFormat.channelCount == 2 &&
            (inputAudioFormat.encoding == C.ENCODING_PCM_16BIT || inputAudioFormat.encoding == C.ENCODING_PCM_FLOAT)
        ) {
            inputAudioFormat
        } else {
            AudioProcessor.AudioFormat.NOT_SET
        }

    /** See [EightDKernel.markStarted]; called from this processor's player's own listener. */
    fun markStarted() = kernel.markStarted()

    // No onFlush: a flush keeps the phase (see EightDKernel).
    override fun onReset() = kernel.reset()

    override fun queueInput(inputBuffer: ByteBuffer) {
        if (!inputBuffer.hasRemaining()) return
        val output = replaceOutputBuffer(inputBuffer.remaining()).order(ByteOrder.nativeOrder())
        kernel.beginBuffer(inputAudioFormat.sampleRate)
        if (kernel.isBypassed) {
            output.put(inputBuffer)
        } else {
            inputBuffer.order(ByteOrder.nativeOrder())
            if (inputAudioFormat.encoding == C.ENCODING_PCM_FLOAT) {
                while (inputBuffer.remaining() >= 8) {
                    kernel.process(inputBuffer.float.toDouble(), inputBuffer.float.toDouble())
                    output.putFloat(kernel.left.toFloat())
                    output.putFloat(kernel.right.toFloat())
                }
            } else {
                while (inputBuffer.remaining() >= 4) {
                    kernel.process(inputBuffer.short / 32768.0, inputBuffer.short / 32768.0)
                    output.putShort((kernel.left * 32768).roundToInt().coerceIn(-32768, 32767).toShort())
                    output.putShort((kernel.right * 32768).roundToInt().coerceIn(-32768, 32767).toShort())
                }
            }
            // Audio buffers are frame-aligned; still always consume malformed trailing bytes.
            while (inputBuffer.hasRemaining()) output.put(inputBuffer.get())
        }
        output.flip()
    }
}
