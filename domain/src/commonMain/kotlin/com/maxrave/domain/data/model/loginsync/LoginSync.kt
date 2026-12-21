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

package com.maxrave.domain.data.model.loginsync

/**
 * A sign-in the phone can hand to the desktop. Only sign-ins travel — never settings or API keys.
 * Discord is not one: the desktop logs in to Discord through its own browser, and a token the phone's
 * build uses would not work there anyway.
 */
enum class LoginSyncService(
    val label: String,
) {
    YOUTUBE("YouTube Music"),
    SPOTIFY("Spotify"),
    LASTFM("Last.fm"),
}

/** The computer the phone is about to trust, as the computer names itself. */
data class DesktopInfo(
    val name: String,
    val os: String,
)

/** One address the computer can be reached on, labelled by the interface it belongs to. */
data class NetAddress(
    val interfaceName: String,
    val ip: String,
)

sealed interface LoginSyncHostState {
    data object Starting : LoginSyncHostState

    /** [invite] is what the QR encodes; it carries [selected] only — the user picks the address. */
    data class Waiting(
        val invite: String,
        val addresses: List<NetAddress>,
        val selected: NetAddress,
    ) : LoginSyncHostState

    /** A phone holding this QR's key has said hello and is choosing what to send. */
    data object Connected : LoginSyncHostState

    data class Done(
        val services: List<LoginSyncService>,
    ) : LoginSyncHostState

    data object Expired : LoginSyncHostState

    /** The phone got through, but what it sent could not be taken. */
    data class Rejected(
        val reason: String,
    ) : LoginSyncHostState

    data object NoNetwork : LoginSyncHostState

    data class Failed(
        val message: String,
    ) : LoginSyncHostState
}

class LoginSyncException(
    val reason: Reason,
    val detail: String?,
) : Exception(detail) {
    enum class Reason {
        /** No address in the QR answered with this QR's key. */
        UNREACHABLE,

        /** The computer no longer accepts this code: it expired, or another phone finished first. */
        CODE_EXPIRED,
        FAILED,
    }
}
