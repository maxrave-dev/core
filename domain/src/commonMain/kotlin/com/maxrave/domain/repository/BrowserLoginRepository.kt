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

/** Desktop-only source of sign-ins. Discovery never requests an OS storage key. */
interface BrowserLoginRepository {
    suspend fun profiles(target: BrowserLoginTarget = BrowserLoginTarget.YOUTUBE): List<BrowserProfile>

    /** Reads only the selected service; Spotify imports contain sp_dc alone. */
    suspend fun cookies(profile: BrowserProfile, target: BrowserLoginTarget): BrowserCookies

    /** Reads only YouTube cookies from the explicitly selected profile. */
    suspend fun youTubeCookies(profile: BrowserProfile): BrowserCookies = cookies(profile, BrowserLoginTarget.YOUTUBE)

    /**
     * Reads the YouTube cookies of the profile with this [BrowserProfile.key] again. The user is asked for nothing:
     * where the system would have to ask, this fails.
     */
    suspend fun youTubeCookiesAgain(key: String): BrowserCookies
}

enum class BrowserLoginTarget { YOUTUBE, SPOTIFY }

data class BrowserProfile(
    val id: String,
    val browser: String,
    val name: String,
    val status: BrowserProfileStatus,
    /** macOS asks the user before the cookies of this browser can be read. */
    val keychain: Boolean = false,
) {
    /** The same each time the browsers are read, so it can be kept. */
    val key: String get() = "$browser:$id"
}

/** Cookie presence is a hint, not proof that the service will accept the session. */
enum class BrowserProfileStatus {
    COOKIES_FOUND,
    NO_COOKIES,
    PERMISSION_REQUIRED,
    UNREADABLE,
    UNSUPPORTED,
}

/** Not a data class: generated toString/copy must not expose credential values. */
class BrowserCookies(
    val cookie: String,
    val netscapeCookie: String,
) {
    override fun toString(): String = "BrowserCookies(<redacted>)"
}

enum class BrowserLoginFailure {
    FILE_ACCESS_DENIED,
    ACCESS_DENIED,
    KEY_UNAVAILABLE,
    UNSUPPORTED_ENCRYPTION,
    DATABASE_BUSY,
    INVALID_DATA,
    NO_COOKIES,
}

/** Public errors contain a category only, never native errors, paths, cookie values or keys. */
class BrowserLoginException(
    val reason: BrowserLoginFailure,
) : Exception(reason.name)
