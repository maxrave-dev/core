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
