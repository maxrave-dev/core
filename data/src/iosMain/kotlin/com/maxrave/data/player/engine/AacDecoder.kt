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

@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package com.maxrave.data.player.engine

import kotlinx.cinterop.ByteVar
import kotlinx.cinterop.UIntVar
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.alloc
import kotlinx.cinterop.allocArray
import kotlinx.cinterop.get
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.plus
import kotlinx.cinterop.pointed
import kotlinx.cinterop.ptr
import kotlinx.cinterop.reinterpret
import kotlinx.cinterop.sizeOf
import kotlinx.cinterop.usePinned
import kotlinx.cinterop.value
import platform.AVFAudio.AVAudioCompressedBuffer
import platform.AVFAudio.AVAudioConverter
import platform.AVFAudio.AVAudioConverterInputStatus_EndOfStream
import platform.AVFAudio.AVAudioConverterInputStatus_HaveData
import platform.AVFAudio.AVAudioConverterInputStatus_NoDataNow
import platform.AVFAudio.AVAudioConverterOutputStatus_Error
import platform.AVFAudio.AVAudioConverterOutputStatus_HaveData
import platform.AVFAudio.AVAudioFormat
import platform.AVFAudio.AVAudioPCMBuffer
import platform.AudioToolbox.AudioFormatGetProperty
import platform.AudioToolbox.AudioFormatGetPropertyInfo
import platform.AudioToolbox.AudioFormatInfo
import platform.AudioToolbox.kAudioFormatProperty_FormatInfo
import platform.AudioToolbox.kAudioFormatProperty_FormatList
import platform.CoreAudioTypes.AudioFormatListItem
import platform.CoreAudioTypes.AudioStreamBasicDescription
import platform.CoreAudioTypes.kAudioFormatMPEG4AAC
import platform.Foundation.NSData
import platform.Foundation.create
import platform.posix.memcpy

/** The engine's sample rate; AudioConverter resamples anything else to it. YouTube's AAC is 44.1 kHz. */
internal const val ENGINE_SAMPLE_RATE = 44_100

/**
 * AAC packets from an fMP4 to float PCM at [ENGINE_SAMPLE_RATE], through AVAudioConverter with the
 * track's esds as its magic cookie. Measured on the Mac against ffmpeg on the same files: AAC-LC matches
 * sample for sample from the first packet (the converter trims nothing, so the edit list does), and a
 * decode started at a fragment lines up exactly with a decode of the whole file.
 *
 * Decoded frames land in [left] and [right]; a mono track fills both with the same signal at full level,
 * as AVPlayer plays it (the converter alone would put it in the left channel only).
 */
internal class AacDecoder(
    cookie: ByteArray,
) {
    private val inputFormat: AVAudioFormat = compressedFormat(cookie) ?: error("Unsupported AAC format")
    private val mono = inputFormat.channelCount == 1u
    private val outputFormat = AVAudioFormat(standardFormatWithSampleRate = ENGINE_SAMPLE_RATE.toDouble(), channels = if (mono) 1u else 2u)
    private val converter: AVAudioConverter =
        AVAudioConverter(fromFormat = inputFormat, toFormat = outputFormat).also { converter ->
            converter.magicCookie = cookie.usePinned { NSData.create(bytes = it.addressOf(0), length = cookie.size.toULong()) }
        }
    private val pcm = AVAudioPCMBuffer(pCMFormat = outputFormat, frameCapacity = OUTPUT_CAPACITY.toUInt())

    var left = FloatArray(OUTPUT_CAPACITY)
        private set
    var right = FloatArray(OUTPUT_CAPACITY)
        private set

    /**
     * Decodes [samples], whose bytes are in [bytes] starting at file offset [base]; returns how many
     * frames are now in [left] and [right]. [endOfStream] (with no samples) drains what the decoder holds back.
     */
    fun decode(
        bytes: ByteArray,
        base: Long,
        samples: List<Fmp4Sample>,
        endOfStream: Boolean = false,
    ): Int {
        val input = if (samples.isEmpty()) null else compressedBuffer(bytes, base, samples)
        var given = input == null
        var produced = 0
        while (true) {
            pcm.frameLength = 0u
            val status =
                converter.convertToBuffer(pcm, null) { _, outStatus ->
                    if (!given) {
                        given = true
                        outStatus?.pointed?.value = AVAudioConverterInputStatus_HaveData
                        input
                    } else {
                        outStatus?.pointed?.value = if (endOfStream) AVAudioConverterInputStatus_EndOfStream else AVAudioConverterInputStatus_NoDataNow
                        null
                    }
                }
            val frames = pcm.frameLength.toInt()
            if (frames > 0) {
                if (produced + frames > left.size) {
                    left = left.copyOf(maxOf(left.size * 2, produced + frames))
                    right = right.copyOf(left.size)
                }
                val channels = pcm.floatChannelData ?: break
                val l = channels[0] ?: break
                val r = if (mono) l else channels[1] ?: l
                for (i in 0 until frames) {
                    left[produced + i] = l[i]
                    right[produced + i] = r[i]
                }
                produced += frames
            }
            if (status == AVAudioConverterOutputStatus_Error) error("AAC decoding failed")
            if (status != AVAudioConverterOutputStatus_HaveData || frames == 0) break
        }
        return produced
    }

    private fun compressedBuffer(
        bytes: ByteArray,
        base: Long,
        samples: List<Fmp4Sample>,
    ): AVAudioCompressedBuffer {
        val usable = samples.filter { it.offset >= base && it.offset - base + it.size <= bytes.size && it.size > 0 }
        val buffer =
            AVAudioCompressedBuffer(
                format = inputFormat,
                packetCapacity = usable.size.coerceAtLeast(1).toUInt(),
                maximumPacketSize = (usable.maxOfOrNull { it.size } ?: 1).toLong(),
            )
        val data = buffer.data?.reinterpret<ByteVar>() ?: error("No packet buffer")
        val descriptions = buffer.packetDescriptions ?: error("No packet descriptions")
        var at = 0
        bytes.usePinned { pinned ->
            usable.forEachIndexed { k, sample ->
                memcpy(data + at, pinned.addressOf((sample.offset - base).toInt()), sample.size.toULong())
                descriptions[k].mStartOffset = at.toLong()
                descriptions[k].mVariableFramesInPacket = 0u
                descriptions[k].mDataByteSize = sample.size.toUInt()
                at += sample.size
            }
        }
        buffer.packetCount = usable.size.toUInt()
        buffer.byteLength = at.toUInt()
        return buffer
    }

    private companion object {
        /** A batch of [EngineDeck.BATCH_PACKETS] HE-AAC packets, 2048 frames each, with room to spare. */
        const val OUTPUT_CAPACITY = 64 * 2048 + 8192
    }
}

/**
 * The compressed format the cookie describes. FormatInfo needs the format ID filled in, or it guesses
 * (it took an AAC cookie for MPEG-1 at 16 kHz). HE-AAC lists its SBR layer ahead of the AAC-LC core it
 * is built on, so the first entry of the format list is the one to decode; the core alone loses the
 * top octave. A cookie holding only the AudioSpecificConfig is refused: it must be the whole esds.
 */
private fun compressedFormat(cookie: ByteArray): AVAudioFormat? =
    memScoped {
        val asbd = alloc<AudioStreamBasicDescription>()
        asbd.mFormatID = kAudioFormatMPEG4AAC
        val size = alloc<UIntVar>()
        val asbdSize = sizeOf<AudioStreamBasicDescription>()
        cookie.usePinned { pinned ->
            size.value = asbdSize.toUInt()
            if (AudioFormatGetProperty(kAudioFormatProperty_FormatInfo, cookie.size.toUInt(), pinned.addressOf(0), size.ptr, asbd.ptr) != 0) {
                return null
            }
            val info = alloc<AudioFormatInfo>()
            memcpy(info.mASBD.ptr, asbd.ptr, asbdSize.toULong())
            info.mMagicCookie = pinned.addressOf(0)
            info.mMagicCookieSize = cookie.size.toUInt()
            val infoSize = sizeOf<AudioFormatInfo>().toUInt()
            if (AudioFormatGetPropertyInfo(kAudioFormatProperty_FormatList, infoSize, info.ptr, size.ptr) == 0) {
                val count = (size.value.toLong() / sizeOf<AudioFormatListItem>()).toInt()
                if (count > 0) {
                    val list = allocArray<AudioFormatListItem>(count)
                    if (AudioFormatGetProperty(kAudioFormatProperty_FormatList, infoSize, info.ptr, size.ptr, list) == 0 &&
                        list[0].mASBD.mFormatID != 0u
                    ) {
                        memcpy(asbd.ptr, list[0].mASBD.ptr, asbdSize.toULong())
                    }
                }
            }
        }
        AVAudioFormat(streamDescription = asbd.ptr)
    }
