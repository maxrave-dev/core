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

package com.maxrave.domain.notification

import kotlinx.coroutines.flow.StateFlow

/**
 * Desktop-only gateway for native operating-system notifications.
 *
 * Implementations own their native threading, permission lifecycle, and notification handles.
 * Callers only submit logical notification IDs, so no Nucleus or platform type leaks into the UI
 * or media layers.
 */
interface DesktopNotificationManager {
    val permissionState: StateFlow<DesktopNotificationPermissionState>

    /** True only for the macOS reminder shown on a later launch after permission was denied. */
    val shouldShowPermissionDialog: StateFlow<Boolean>

    /** Starts platform initialization and, on first-use macOS installs, requests authorization. */
    fun initialize()

    /** Re-reads macOS authorization after the app regains focus from System Settings. */
    fun refreshPermission()

    /**
     * Posts or replaces a notification under [id]. This method never blocks its caller.
     */
    fun post(
        id: String,
        title: String,
        message: String,
    )

    /** Dismisses a delivered or not-yet-delivered notification under [id]. */
    fun dismiss(id: String)

    /** Closes the macOS reminder, optionally suppressing it on future launches. */
    fun dismissPermissionDialog(doNotShowAgain: Boolean)

    /** Closes the reminder and opens macOS notification settings. */
    fun openNotificationSettings(doNotShowAgain: Boolean)
}

enum class DesktopNotificationPermissionState {
    CHECKING,
    REQUESTING,
    AUTHORIZED,
    DENIED,
    NOT_REQUIRED,
    UNAVAILABLE,
}
