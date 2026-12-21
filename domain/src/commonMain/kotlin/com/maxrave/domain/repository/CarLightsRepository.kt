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

package com.maxrave.domain.repository

import kotlinx.coroutines.flow.StateFlow

/** A Magic CarLight controller seen in a scan. */
data class CarLightDevice(
    val address: String,
    val name: String,
    val rssi: Int,
    /** Plain controllers (MELK-O…) have one zone instead of three. */
    val singleZone: Boolean,
)

sealed interface CarLightStatus {
    data object Off : CarLightStatus

    data class Waiting(
        val name: String,
    ) : CarLightStatus

    data class Connecting(
        val name: String,
    ) : CarLightStatus

    data class Connected(
        val name: String,
    ) : CarLightStatus

    /** Bluetooth is off, or its permission is missing. */
    data object NeedsBluetooth : CarLightStatus

    /** Android 8–11 needs Location on for Bluetooth scans. */
    data object LocationOff : CarLightStatus
}

/**
 * Car interior lights over Bluetooth (Magic CarLight kits). Bound on Android only; the settings
 * page asks Koin for it with getOrNull and hides the group elsewhere.
 */
interface CarLightsRepository {
    val status: StateFlow<CarLightStatus>
    val devices: StateFlow<List<CarLightDevice>>
    val scanning: StateFlow<Boolean>

    fun startScan()

    fun stopScan()

    /** True when Bluetooth is unavailable, off or missing a permission required to scan. */
    fun bluetoothBlocksScan(): Boolean

    /** True on Android 8 to 11 when system Location is off and BLE scans are blocked. */
    fun locationBlocksScan(): Boolean

    fun openLocationSettings()

    fun openBluetoothSettings()

    /** Saves [device] and connects to it. */
    fun connect(device: CarLightDevice)

    fun disconnect()

    /** Forgets the saved light: no more auto-connect. */
    fun forget()

    /** Re-reads the settings (switches, zones, theme colours) and applies them. */
    fun refresh()
}

/** Plain controllers (`MELK-O…`) have one zone, driven by the central role (Metrolist's CarLightProtocol). */
fun isSingleZoneCarLight(name: String): Boolean = name.startsWith("MELK-O")
