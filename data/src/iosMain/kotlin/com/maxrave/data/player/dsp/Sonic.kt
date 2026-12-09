/*
 * Copyright (C) 2017 The Android Open Source Project
 * Copyright (C) 2010 Bill Cox, Sonic Library
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package com.maxrave.data.player.dsp

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToLong

/**
 * Sonic time/pitch stretching, ported from media3's `androidx.media3.common.audio.Sonic` (release
 * branch, float path only), itself based on https://github.com/waywardgeek/sonic. Android shifts
 * pitch with this same algorithm.
 *
 * Input and output rates are the same here. Unlike media3's, [pitch] may change between calls: the
 * resampler restarts its phase when the rate changes, where media3 would fail its state check.
 */
internal class Sonic(
    private val sampleRateHz: Int,
    private val channelCount: Int,
    capacityFrames: Int,
) {
    var speed: Float = 1f

    var pitch: Float = 1f

    private val minPeriod = sampleRateHz / MAXIMUM_PITCH
    private val maxPeriod = sampleRateHz / MINIMUM_PITCH

    /** Frames Sonic holds back before it can process: two of the longest pitch periods. */
    val maxRequiredFrameCount = 2 * maxPeriod

    /** The longest pitch period, in frames. */
    val maxPeriodFrames: Int get() = maxPeriod

    private val downSampleBuffer = FloatArray(maxRequiredFrameCount)
    private var inputBuffer = FloatArray(max(capacityFrames, maxRequiredFrameCount) * channelCount)
    private var outputBuffer = FloatArray(max(capacityFrames, maxRequiredFrameCount) * channelCount)
    private var pitchBuffer = FloatArray(max(capacityFrames, maxRequiredFrameCount) * channelCount)

    private var inputFrameCount = 0
    private var outputFrameCount = 0
    private var pitchFrameCount = 0
    private var oldRatePosition = 0
    private var newRatePosition = 0
    private var remainingInputToCopyFrameCount = 0
    private var prevPeriod = 0
    private var accumulatedSpeedAdjustmentError = 0.0
    private var minDiff = 0.0
    private var maxDiff = 0.0
    private var prevMinDiff = 0.0
    private var appliedRate = 0f

    /** Queues [frames] interleaved frames from [samples] and processes what it can. */
    fun queueInput(
        samples: FloatArray,
        frames: Int,
    ) {
        ensureInput(frames)
        samples.copyInto(inputBuffer, inputFrameCount * channelCount, 0, frames * channelCount)
        inputFrameCount += frames
        processStreamInput()
    }

    /** Moves up to [maxFrames] processed frames into [target], interleaved; returns how many. */
    fun readOutput(
        target: FloatArray,
        maxFrames: Int,
    ): Int {
        val frames = min(maxFrames, outputFrameCount)
        outputBuffer.copyInto(target, 0, 0, frames * channelCount)
        outputFrameCount -= frames
        outputBuffer.copyInto(outputBuffer, 0, frames * channelCount, (frames + outputFrameCount) * channelCount)
        return frames
    }

    /** Clears state in preparation for receiving a new stream of input buffers. */
    fun flush() {
        inputFrameCount = 0
        outputFrameCount = 0
        pitchFrameCount = 0
        oldRatePosition = 0
        newRatePosition = 0
        remainingInputToCopyFrameCount = 0
        prevPeriod = 0
        accumulatedSpeedAdjustmentError = 0.0
        prevMinDiff = 0.0
        minDiff = 0.0
        maxDiff = 0.0
        appliedRate = 0f
    }

    private fun copyToOutput(
        positionFrames: Int,
        frameCount: Int,
    ) {
        ensureOutput(frameCount)
        inputBuffer.copyInto(
            outputBuffer,
            outputFrameCount * channelCount,
            positionFrames * channelCount,
            (positionFrames + frameCount) * channelCount,
        )
        outputFrameCount += frameCount
    }

    private fun copyInputToOutput(positionFrames: Int): Int {
        val frameCount = min(maxRequiredFrameCount, remainingInputToCopyFrameCount)
        copyToOutput(positionFrames, frameCount)
        remainingInputToCopyFrameCount -= frameCount
        return frameCount
    }

    private fun findPitchPeriod(positionFrames: Int): Int {
        // AMDF, down-sampled to ~4 kHz first, then again over a narrower range without down-sampling.
        var period: Int
        val skip = if (sampleRateHz > AMDF_FREQUENCY) sampleRateHz / AMDF_FREQUENCY else 1
        if (channelCount == 1 && skip == 1) {
            period = findPitchPeriodInRange(inputBuffer, positionFrames, minPeriod, maxPeriod)
        } else {
            downSampleInput(positionFrames, skip)
            period = findPitchPeriodInRange(downSampleBuffer, 0, minPeriod / skip, maxPeriod / skip)
            if (skip != 1) {
                period *= skip
                var minP = period - skip * 4
                var maxP = period + skip * 4
                if (minP < minPeriod) minP = minPeriod
                if (maxP > maxPeriod) maxP = maxPeriod
                if (channelCount == 1) {
                    period = findPitchPeriodInRange(inputBuffer, positionFrames, minP, maxP)
                } else {
                    downSampleInput(positionFrames, 1)
                    period = findPitchPeriodInRange(downSampleBuffer, 0, minP, maxP)
                }
            }
        }
        val retPeriod = if (isPreviousPeriodBetter()) prevPeriod else period
        prevMinDiff = minDiff
        prevPeriod = period
        return retPeriod
    }

    private fun adjustRate(
        rate: Float,
        originalOutputFrameCount: Int,
    ) {
        if (outputFrameCount == originalOutputFrameCount) return
        var newSampleRate = (sampleRateHz / rate).toLong()
        var oldSampleRate = sampleRateHz.toLong()
        while (newSampleRate != 0L && oldSampleRate != 0L && newSampleRate % 2 == 0L && oldSampleRate % 2 == 0L) {
            newSampleRate /= 2
            oldSampleRate /= 2
        }
        if (rate != appliedRate) {
            // The ratio between the two positions belongs to the old rate.
            appliedRate = rate
            oldRatePosition = 0
            newRatePosition = 0
        }
        moveNewSamplesToPitchBuffer(originalOutputFrameCount)
        // Leave at least one pitch sample in the buffer.
        for (position in 0 until pitchFrameCount - 1) {
            while ((oldRatePosition + 1).toLong() * newSampleRate > newRatePosition.toLong() * oldSampleRate) {
                ensureOutput(1)
                interpolateFrame(position, oldSampleRate, newSampleRate)
                newRatePosition++
                outputFrameCount++
            }
            oldRatePosition++
            if (oldRatePosition.toLong() == oldSampleRate) {
                oldRatePosition = 0
                newRatePosition = 0
            }
        }
        removePitchFrames(pitchFrameCount - 1)
    }

    private fun moveNewSamplesToPitchBuffer(originalOutputFrameCount: Int) {
        val frameCount = outputFrameCount - originalOutputFrameCount
        ensurePitch(frameCount)
        outputBuffer.copyInto(
            pitchBuffer,
            pitchFrameCount * channelCount,
            originalOutputFrameCount * channelCount,
            (originalOutputFrameCount + frameCount) * channelCount,
        )
        outputFrameCount = originalOutputFrameCount
        pitchFrameCount += frameCount
    }

    private fun removePitchFrames(frameCount: Int) {
        if (frameCount <= 0) return
        pitchBuffer.copyInto(pitchBuffer, 0, frameCount * channelCount, pitchFrameCount * channelCount)
        pitchFrameCount -= frameCount
    }

    private fun skipPitchPeriod(
        position: Int,
        speed: Double,
        period: Int,
    ): Int {
        // Skip over a pitch period, and copy period/speed samples to the output.
        val newFrameCount: Int
        if (speed >= 2.0) {
            val expectedFrameCount = period / (speed - 1.0) + accumulatedSpeedAdjustmentError
            newFrameCount = expectedFrameCount.roundToLong().toInt()
            accumulatedSpeedAdjustmentError = expectedFrameCount - newFrameCount
        } else {
            newFrameCount = period
            val expectedInputToCopy = period * (2.0 - speed) / (speed - 1.0) + accumulatedSpeedAdjustmentError
            remainingInputToCopyFrameCount = expectedInputToCopy.roundToLong().toInt()
            accumulatedSpeedAdjustmentError = expectedInputToCopy - remainingInputToCopyFrameCount
        }
        ensureOutput(newFrameCount)
        overlapAdd(newFrameCount, outputFrameCount, position, position + period)
        outputFrameCount += newFrameCount
        return newFrameCount
    }

    private fun insertPitchPeriod(
        position: Int,
        speed: Double,
        period: Int,
    ): Int {
        // Insert a pitch period, and determine how much input to copy directly.
        val newFrameCount: Int
        if (speed < 0.5) {
            val expectedFrameCount = period * speed / (1.0 - speed) + accumulatedSpeedAdjustmentError
            newFrameCount = expectedFrameCount.roundToLong().toInt()
            accumulatedSpeedAdjustmentError = expectedFrameCount - newFrameCount
        } else {
            newFrameCount = period
            val expectedInputToCopy = period * (2.0 * speed - 1.0) / (1.0 - speed) + accumulatedSpeedAdjustmentError
            remainingInputToCopyFrameCount = expectedInputToCopy.roundToLong().toInt()
            accumulatedSpeedAdjustmentError = expectedInputToCopy - remainingInputToCopyFrameCount
        }
        ensureOutput(period + newFrameCount)
        inputBuffer.copyInto(
            outputBuffer,
            outputFrameCount * channelCount,
            position * channelCount,
            (position + period) * channelCount,
        )
        overlapAdd(newFrameCount, outputFrameCount + period, position + period, position)
        outputFrameCount += period + newFrameCount
        return newFrameCount
    }

    private fun changeSpeed(speed: Double) {
        if (inputFrameCount < maxRequiredFrameCount) return
        val frameCount = inputFrameCount
        var positionFrames = 0
        do {
            if (remainingInputToCopyFrameCount > 0) {
                positionFrames += copyInputToOutput(positionFrames)
            } else {
                val period = findPitchPeriod(positionFrames)
                positionFrames +=
                    if (speed > 1.0) {
                        period + skipPitchPeriod(positionFrames, speed, period)
                    } else {
                        insertPitchPeriod(positionFrames, speed, period)
                    }
            }
        } while (positionFrames + maxRequiredFrameCount <= frameCount)
        removeProcessedInputFrames(positionFrames)
    }

    private fun removeProcessedInputFrames(positionFrames: Int) {
        val remainingFrames = inputFrameCount - positionFrames
        inputBuffer.copyInto(inputBuffer, 0, positionFrames * channelCount, inputFrameCount * channelCount)
        inputFrameCount = remainingFrames
    }

    private fun processStreamInput() {
        // Resample as many pitch periods as we have buffered on the input.
        val originalOutputFrameCount = outputFrameCount
        val s = (speed / pitch).toDouble()
        val r = pitch
        if (s > MINIMUM_SPEEDUP_RATE || s < MINIMUM_SLOWDOWN_RATE) {
            changeSpeed(s)
        } else {
            copyToOutput(0, inputFrameCount)
            inputFrameCount = 0
        }
        if (r != 1f) adjustRate(r, originalOutputFrameCount)
    }

    private fun interpolateFrame(
        positionFrame: Int,
        oldSampleRate: Long,
        newSampleRate: Long,
    ) {
        for (i in 0 until channelCount) {
            outputBuffer[outputFrameCount * channelCount + i] =
                interpolate(pitchBuffer, positionFrame * channelCount + i, oldSampleRate, newSampleRate)
        }
    }

    private fun interpolate(
        samples: FloatArray,
        inPos: Int,
        oldSampleRate: Long,
        newSampleRate: Long,
    ): Float {
        val left = samples[inPos]
        val right = samples[inPos + channelCount]
        val position = newRatePosition * oldSampleRate
        val leftPosition = oldRatePosition * newSampleRate
        val rightPosition = (oldRatePosition + 1) * newSampleRate
        val ratio = rightPosition - position
        val width = rightPosition - leftPosition
        return (ratio * left + (width - ratio) * right) / width
    }

    private fun isPreviousPeriodBetter(): Boolean {
        if (minDiff == 0.0 || prevPeriod == 0) return false
        // Got a reasonable match this period.
        if (maxDiff > minDiff * 3) return false
        // Mismatch is not that much greater this period.
        if (minDiff * 2 <= prevMinDiff * 3) return false
        return true
    }

    private fun downSampleInput(
        positionFrames: Int,
        skip: Int,
    ) {
        // Average skip frames (and the channels) into each down-sampled value.
        val frameCount = maxRequiredFrameCount / skip
        val samplesPerValue = channelCount * skip
        val start = positionFrames * channelCount
        for (i in 0 until frameCount) {
            var value = 0.0
            for (j in 0 until samplesPerValue) {
                value += inputBuffer[start + i * samplesPerValue + j]
            }
            value /= samplesPerValue
            downSampleBuffer[i] = value.toFloat()
        }
    }

    private fun findPitchPeriodInRange(
        samples: FloatArray,
        positionFrames: Int,
        minPeriod: Int,
        maxPeriod: Int,
    ): Int {
        // Find the best frequency match in the range; just the first channel.
        var bestPeriod = 0
        var worstPeriod = 255
        var minDiff = 1.0
        var maxDiff = 0.0
        val start = positionFrames * channelCount
        for (period in minPeriod..maxPeriod) {
            var diff = 0.0
            for (i in 0 until period) {
                val sVal = samples[start + i]
                val pVal = samples[start + period + i]
                diff += abs(sVal - pVal)
            }
            if (diff * bestPeriod < minDiff * period) {
                minDiff = diff
                bestPeriod = period
            }
            if (diff * worstPeriod > maxDiff * period) {
                maxDiff = diff
                worstPeriod = period
            }
        }
        this.minDiff = minDiff / bestPeriod
        this.maxDiff = maxDiff / worstPeriod
        return bestPeriod
    }

    private fun overlapAdd(
        frameCount: Int,
        outPosition: Int,
        rampDownPosition: Int,
        rampUpPosition: Int,
    ) {
        for (i in 0 until channelCount) {
            var o = outPosition * channelCount + i
            var u = rampUpPosition * channelCount + i
            var d = rampDownPosition * channelCount + i
            for (t in 0 until frameCount) {
                outputBuffer[o] = (inputBuffer[d] * (frameCount - t) + inputBuffer[u] * t) / frameCount
                o += channelCount
                d += channelCount
                u += channelCount
            }
        }
    }

    private fun ensureInput(additionalFrameCount: Int) {
        inputBuffer = ensureSpace(inputBuffer, inputFrameCount, additionalFrameCount)
    }

    private fun ensureOutput(additionalFrameCount: Int) {
        outputBuffer = ensureSpace(outputBuffer, outputFrameCount, additionalFrameCount)
    }

    private fun ensurePitch(additionalFrameCount: Int) {
        pitchBuffer = ensureSpace(pitchBuffer, pitchFrameCount, additionalFrameCount)
    }

    private fun ensureSpace(
        buffer: FloatArray,
        frameCount: Int,
        additionalFrameCount: Int,
    ): FloatArray {
        val capacityFrames = buffer.size / channelCount
        if (frameCount + additionalFrameCount <= capacityFrames) return buffer
        return buffer.copyOf((3 * capacityFrames / 2 + additionalFrameCount) * channelCount)
    }

    private companion object {
        const val MINIMUM_PITCH = 65
        const val MAXIMUM_PITCH = 400
        const val AMDF_FREQUENCY = 4000
        const val MINIMUM_SPEEDUP_RATE = 1.00001f
        const val MINIMUM_SLOWDOWN_RATE = 0.99999f
    }
}
