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

package com.maxrave.domain.data.player

/**
 * One place the sound can leave by: the device's own speaker, a wired or Bluetooth headset, a USB
 * DAC, HDMI.
 *
 * [id] is opaque — only the backend that listed the output can route to it (an `AudioDeviceInfo`
 * id on Android, an mpv `audio-device` name on desktop). [isActive] marks the one the sound is
 * leaving by right now, whether the user picked it or the system did. [key] names the device itself:
 * it survives a reconnect, which [id] need not, so it is what an equalizer curve is stored under.
 */
data class AudioOutput(
    val id: String,
    val name: String,
    val kind: AudioOutputKind,
    val isActive: Boolean,
    val key: String = id,
)

enum class AudioOutputKind {
    DEVICE_SPEAKER,
    WIRED,
    BLUETOOTH,
    USB,
    HDMI,
    OTHER,
}
