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

package org.simpmusic.loginsync

/** Cryptographically strong random bytes. */
internal expect fun secureRandomBytes(size: Int): ByteArray

internal expect fun gzipBytes(plain: ByteArray): ByteArray

/** Null when [packed] inflates past [maxPlainBytes]. */
internal expect fun gunzipBytes(
    packed: ByteArray,
    maxPlainBytes: Int,
): ByteArray?

/**
 * Sends [payload] to every address in [destinations] on [port] and hands each reply, with the
 * address it came from, to [answer] until one returns non-null or the listening window ends.
 */
internal expect suspend fun udpProbe(
    payload: ByteArray,
    destinations: List<String>,
    port: Int,
    answer: (data: ByteArray, host: String) -> LocatedDesktop?,
): LocatedDesktop?

/** This device's IPv4 addresses on networks a computer could share (no cellular, VPN or tunnel). */
internal expect fun lanOwnAddresses(): List<String>

internal expect fun lanBroadcastAddresses(): List<String>
