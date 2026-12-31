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

package com.maxrave.domain.utils

/**
 * Whether [version] has to be updated to [other], number by number: "2.9.0" is behind "2.10.0". A hotfix
 * ("2.9.0-hf") has the numbers of the release it fixes, so only its suffix tells it apart; "-dev" is no
 * version of its own. False when either is unknown.
 */
fun isVersionBehind(
    version: String,
    other: String,
): Boolean {
    val mine = numbers(version)
    val theirs = numbers(other)
    if (mine.isEmpty() || theirs.isEmpty()) return false
    for (i in 0 until maxOf(mine.size, theirs.size)) {
        val diff = mine.getOrElse(i) { 0 }.compareTo(theirs.getOrElse(i) { 0 })
        if (diff != 0) return diff < 0
    }
    return suffix(version) != suffix(other)
}

private fun suffix(version: String): String = version.removeSuffix("-dev").substringAfter('-', "")

private fun numbers(version: String): List<Int> =
    version
        .removePrefix("v")
        .substringBefore('-')
        .split('.')
        .mapNotNull { it.trim().toIntOrNull() }
