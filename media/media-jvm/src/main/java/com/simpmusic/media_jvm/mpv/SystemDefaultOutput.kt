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

package com.simpmusic.media_jvm.mpv

import com.maxrave.logger.Logger
import com.sun.jna.Function
import com.sun.jna.Memory
import com.sun.jna.Native
import com.sun.jna.NativeLibrary
import com.sun.jna.Platform
import com.sun.jna.Pointer
import com.sun.jna.ptr.FloatByReference
import com.sun.jna.ptr.IntByReference
import com.sun.jna.ptr.PointerByReference
import java.util.concurrent.TimeUnit

/**
 * The output device the computer is set to, by the id the system gives it. mpv itself only says `auto`.
 *
 * The ids are the ones mpv lists its devices under, without the driver in front: CoreAudio's device UID,
 * the WASAPI endpoint, the PulseAudio or PipeWire sink. Asked for, never listened to: a CoreAudio
 * property listener left behind by mpv already crashed this app once.
 */
internal object SystemDefaultOutput {
    private const val TAG = "SystemDefaultOutput"
    private const val PACTL_TIMEOUT_MS = 1_000L

    @Volatile
    private var failureLogged = false

    @Volatile
    private var muteFailureLogged = false

    /**
     * Whether the default output is muted or turned all the way down, for "Pause when muted".
     *
     * @return null when the system cannot say, a device with no volume of its own included. Blocks for a
     *   moment, on Linux for up to two seconds.
     */
    fun readMuted(): Boolean? =
        runCatching {
            when {
                Platform.isMac() -> readMacMuted()
                Platform.isWindows() -> readWindowsMuted()
                else -> readPulseMuted()
            }
        }.onFailure {
            // Asked every second: once is enough to say that this system has no answer.
            if (!muteFailureLogged) Logger.w(TAG, "Could not read whether the default output is muted: $it")
            muteFailureLogged = true
        }.getOrNull()

    /** @return null when the system cannot say. Blocks for a moment, on Linux for up to a second. */
    fun read(): String? =
        runCatching {
            when {
                Platform.isMac() -> readMac()
                Platform.isWindows() -> readWindows()
                else -> readPulse()
            }
        }.onFailure {
            // Asked every few seconds: once is enough to say that this system has no answer.
            if (!failureLogged) Logger.w(TAG, "Could not read the default output: $it")
            failureLogged = true
        }.getOrNull()
            ?.takeIf { it.isNotBlank() }

    // ---- macOS: CoreAudio's C API ----

    private val coreAudio by lazy { NativeLibrary.getInstance("CoreAudio") }
    private val coreFoundation by lazy { NativeLibrary.getInstance("CoreFoundation") }

    private fun readMac(): String? {
        val device = IntByReference()
        if (!audioProperty(SYSTEM_OBJECT, DEFAULT_OUTPUT_DEVICE, Int.SIZE_BYTES, device.pointer)) return null
        val uid = PointerByReference()
        if (!audioProperty(device.value, DEVICE_UID, Native.POINTER_SIZE, uid.pointer)) return null
        val string = uid.value ?: return null
        try {
            val buffer = Memory(UID_BYTES)
            val copied = coreFoundation.getFunction("CFStringGetCString").invokeInt(arrayOf(string, buffer, UID_BYTES, CF_UTF8))
            // A Boolean comes back in the low byte only.
            return if (copied and 0xFF != 0) buffer.getString(0, "UTF-8") else null
        } finally {
            coreFoundation.getFunction("CFRelease").invokeVoid(arrayOf(string))
        }
    }

    /**
     * The device's own mute switch first, then its overall volume, which is what the volume keys move. Both
     * read through AudioObjectGetPropertyData; measured on macOS 27 for the built-in output.
     */
    private fun readMacMuted(): Boolean? {
        val device = IntByReference()
        if (!audioProperty(SYSTEM_OBJECT, DEFAULT_OUTPUT_DEVICE, Int.SIZE_BYTES, device.pointer)) return null
        val mute = IntByReference()
        val muteRead = audioProperty(device.value, DEVICE_MUTE, Int.SIZE_BYTES, mute.pointer, SCOPE_OUTPUT)
        if (muteRead && mute.value != 0) return true
        val volume = FloatByReference()
        if (!audioProperty(device.value, VIRTUAL_MAIN_VOLUME, Float.SIZE_BYTES, volume.pointer, SCOPE_OUTPUT)) {
            return if (muteRead) false else null
        }
        return volume.value <= 0f
    }

    private fun audioProperty(
        objectId: Int,
        selector: Int,
        size: Int,
        into: Pointer,
        scope: Int = SCOPE_GLOBAL,
    ): Boolean {
        val address = Memory(3L * Int.SIZE_BYTES)
        address.setInt(0, selector)
        address.setInt(4, scope)
        address.setInt(8, 0)
        val status =
            coreAudio
                .getFunction("AudioObjectGetPropertyData")
                .invokeInt(arrayOf(objectId, address, 0, Pointer.NULL, IntByReference(size), into))
        return status == 0
    }

    private const val SYSTEM_OBJECT = 1
    private const val DEFAULT_OUTPUT_DEVICE = 0x644F7574 // 'dOut'
    private const val DEVICE_UID = 0x75696420 // 'uid '
    private const val SCOPE_GLOBAL = 0x676C6F62 // 'glob'
    private const val SCOPE_OUTPUT = 0x6F757470 // 'outp'
    private const val DEVICE_MUTE = 0x6D757465 // 'mute', a UInt32
    private const val VIRTUAL_MAIN_VOLUME = 0x766D7663 // 'vmvc', a Float32 from 0 to 1
    private const val CF_UTF8 = 0x08000100
    private const val UID_BYTES = 1_024L

    // ---- Windows: the MMDevice COM API, the one mpv's wasapi driver asks ----

    private fun readWindows(): String? {
        val ole32 = NativeLibrary.getInstance("ole32")
        val init = ole32.getFunction("CoInitializeEx").invokeInt(arrayOf(Pointer.NULL, 0))
        try {
            val enumerator = PointerByReference()
            val created =
                ole32
                    .getFunction("CoCreateInstance")
                    .invokeInt(arrayOf(guid(DEVICE_ENUMERATOR_CLASS), Pointer.NULL, CLSCTX_ALL, guid(DEVICE_ENUMERATOR), enumerator))
            if (created < 0) return null
            try {
                val device = PointerByReference()
                if (comCall(enumerator.value, GET_DEFAULT_AUDIO_ENDPOINT, E_RENDER, E_MULTIMEDIA, device) < 0) return null
                try {
                    val id = PointerByReference()
                    if (comCall(device.value, GET_ID, id) < 0) return null
                    val string = id.value ?: return null
                    try {
                        return string.getWideString(0).removePrefix(ENDPOINT_PREFIX)
                    } finally {
                        ole32.getFunction("CoTaskMemFree").invokeVoid(arrayOf(string))
                    }
                } finally {
                    comCall(device.value, RELEASE)
                }
            } finally {
                comCall(enumerator.value, RELEASE)
            }
        } finally {
            // Negative: this thread already runs COM in the other mode, and whoever set that up owns it.
            if (init >= 0) ole32.getFunction("CoUninitialize").invokeVoid(emptyArray<Any>())
        }
    }

    /** The default endpoint's IAudioEndpointVolume: its mute, then its master volume, which the volume keys move. */
    private fun readWindowsMuted(): Boolean? {
        val ole32 = NativeLibrary.getInstance("ole32")
        val init = ole32.getFunction("CoInitializeEx").invokeInt(arrayOf(Pointer.NULL, 0))
        try {
            val enumerator = PointerByReference()
            val created =
                ole32
                    .getFunction("CoCreateInstance")
                    .invokeInt(arrayOf(guid(DEVICE_ENUMERATOR_CLASS), Pointer.NULL, CLSCTX_ALL, guid(DEVICE_ENUMERATOR), enumerator))
            if (created < 0) return null
            try {
                val device = PointerByReference()
                if (comCall(enumerator.value, GET_DEFAULT_AUDIO_ENDPOINT, E_RENDER, E_MULTIMEDIA, device) < 0) return null
                try {
                    val volume = PointerByReference()
                    if (comCall(device.value, ACTIVATE, guid(AUDIO_ENDPOINT_VOLUME), CLSCTX_ALL, Pointer.NULL, volume) < 0) return null
                    try {
                        val muted = IntByReference()
                        val muteRead = comCall(volume.value, GET_MUTE, muted) >= 0
                        if (muteRead && muted.value != 0) return true
                        val level = FloatByReference()
                        if (comCall(volume.value, GET_MASTER_VOLUME_LEVEL_SCALAR, level) < 0) return if (muteRead) false else null
                        return level.value <= 0f
                    } finally {
                        comCall(volume.value, RELEASE)
                    }
                } finally {
                    comCall(device.value, RELEASE)
                }
            } finally {
                comCall(enumerator.value, RELEASE)
            }
        } finally {
            if (init >= 0) ole32.getFunction("CoUninitialize").invokeVoid(emptyArray<Any>())
        }
    }

    /** Calls method number [index] of a COM object: its first field points at the table of methods. */
    private fun comCall(
        target: Pointer,
        index: Int,
        vararg args: Any?,
    ): Int {
        val method = target.getPointer(0).getPointer(index * Native.POINTER_SIZE.toLong())
        return Function.getFunction(method, Function.ALT_CONVENTION).invokeInt(arrayOf(target, *args))
    }

    /** "BCDE0395-E52F-…" as the 16 bytes of a GUID: the first three groups are little-endian numbers. */
    private fun guid(text: String): Memory {
        val hex = text.replace("-", "")
        return Memory(16).apply {
            setInt(0, hex.substring(0, 8).toLong(16).toInt())
            setShort(4, hex.substring(8, 12).toInt(16).toShort())
            setShort(6, hex.substring(12, 16).toInt(16).toShort())
            repeat(8) { i -> setByte(8L + i, hex.substring(16 + i * 2, 18 + i * 2).toInt(16).toByte()) }
        }
    }

    private const val DEVICE_ENUMERATOR_CLASS = "BCDE0395-E52F-467C-8E3D-C4579291692E"
    private const val DEVICE_ENUMERATOR = "A95664D2-9614-4F35-A746-DE8DB63617E6"
    private const val CLSCTX_ALL = 23
    private const val E_RENDER = 0
    private const val E_MULTIMEDIA = 1
    private const val RELEASE = 2
    private const val GET_DEFAULT_AUDIO_ENDPOINT = 4 // IMMDeviceEnumerator
    private const val GET_ID = 5 // IMMDevice
    private const val ACTIVATE = 3 // IMMDevice

    // IAudioEndpointVolume, in endpointvolume.idl's order after IUnknown's three.
    private const val AUDIO_ENDPOINT_VOLUME = "5CDF2C82-841E-4546-9722-0CF74078229A"
    private const val GET_MASTER_VOLUME_LEVEL_SCALAR = 9
    private const val GET_MUTE = 15

    /** mpv leaves this off the names it lists. */
    private const val ENDPOINT_PREFIX = "{0.0.0.00000000}."

    // ---- Linux: PulseAudio, or PipeWire answering for it ----

    /** The default sink's mute, then its volume: muted when every channel is at 0 %. */
    private fun readPulseMuted(): Boolean? {
        val mute = pactl("get-sink-mute", "@DEFAULT_SINK@") ?: return null
        if (mute.trim().endsWith("yes")) return true
        val volume = pactl("get-sink-volume", "@DEFAULT_SINK@") ?: return false
        val channels = PERCENT.findAll(volume).map { it.groupValues[1].toInt() }.toList()
        return channels.isNotEmpty() && channels.all { it == 0 }
    }

    /** "Mute: yes" and "no" are translated, so pactl runs in the C locale. */
    private fun pactl(vararg args: String): String? {
        val builder = ProcessBuilder("pactl", *args).redirectErrorStream(false)
        builder.environment().apply {
            put("LC_ALL", "C")
            remove("LANGUAGE")
        }
        val process = builder.start()
        return try {
            if (!process.waitFor(PACTL_TIMEOUT_MS, TimeUnit.MILLISECONDS) || process.exitValue() != 0) return null
            process.inputStream.bufferedReader().use { it.readText() }
        } finally {
            process.destroyForcibly()
        }
    }

    private val PERCENT = Regex("""(\d+)%""")

    private fun readPulse(): String? {
        val process = ProcessBuilder("pactl", "get-default-sink").redirectErrorStream(false).start()
        return try {
            if (!process.waitFor(PACTL_TIMEOUT_MS, TimeUnit.MILLISECONDS) || process.exitValue() != 0) return null
            process.inputStream.bufferedReader().use { it.readLine()?.trim() }
        } finally {
            process.destroyForcibly()
        }
    }
}
