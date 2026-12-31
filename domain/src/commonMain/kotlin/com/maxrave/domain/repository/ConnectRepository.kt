package com.maxrave.domain.repository

import com.maxrave.domain.data.model.connect.ConnectCommand
import com.maxrave.domain.data.model.connect.ConnectState
import com.maxrave.domain.mediaservice.handler.QueueData
import kotlinx.coroutines.flow.StateFlow

/**
 * SimpMusic Connect: see and drive the user's other devices, and move playback between them.
 *
 * Devices belong together by sharing a connect code. The implementation owns the relay socket, the
 * encryption and the player; nothing above this interface knows any of them exists.
 */
interface ConnectRepository {
    val state: StateFlow<ConnectState>

    /** Starts a new group on this device and returns its code, formatted for reading. */
    suspend fun createGroup(): String

    /** Joins the group of [code]. False when [code] is not a valid code. */
    suspend fun joinGroup(code: String): Boolean

    /** Leaves the group and forgets the code on this device. */
    suspend fun leaveGroup()

    suspend fun setDeviceName(name: String)

    suspend fun setServerUrl(url: String)

    fun sendCommand(
        deviceId: String,
        command: ConnectCommand,
    )

    /**
     * Moves playback — queue, track and position — from [fromDeviceId] to [toDeviceId], and stops
     * it where it was. Either may be this device ([ConnectState.selfId]).
     */
    fun transfer(
        fromDeviceId: String,
        toDeviceId: String,
    )

    /** Asks every device to report itself again. */
    fun refresh()

    /**
     * Starts [queue] on [deviceId] at [index], replacing whatever it was playing, without touching
     * this device's player. [loadType] is one of Config's *_CLICK, as the local handler takes it.
     */
    fun playOn(
        deviceId: String,
        queue: QueueData.Data,
        index: Int,
        loadType: String,
    )
}
