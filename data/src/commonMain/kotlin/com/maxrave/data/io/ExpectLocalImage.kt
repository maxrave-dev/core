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

package com.maxrave.data.io

/**
 * Reads the bytes of an image the user picked, given whatever string the platform's picker handed
 * back — a `content://` uri on Android, a file path or `file:` uri on Desktop.
 *
 * Returns null instead of throwing: every caller is reacting to something the user did, and the
 * picked file can be gone, unreadable, or on a revoked permission by the time it is read.
 */
expect suspend fun readLocalImageBytes(uri: String): ByteArray?
