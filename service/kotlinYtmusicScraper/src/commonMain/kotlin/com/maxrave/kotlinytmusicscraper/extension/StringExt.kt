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

package com.maxrave.kotlinytmusicscraper.extension

import kotlin.random.Random

// MessageDigest on Android and Desktop (StringExt.android.kt / StringExt.jvm.kt); okio on iOS.
expect fun String.sha256(): String

fun randomString(length: Int): String {
    val chars = "0123456789abcdef"
    return (1..length)
        .map { chars[Random.nextInt(chars.length)] }
        .joinToString("")
}

fun String.verifyYouTubePlaylistId(): String = if (startsWith("VL")) this else "VL$this"

fun stripMarkdown(markdown: String): String =
    markdown
        // Remove headings (e.g., # Heading)
        .replace(Regex("""(?m)^#{1,6}\s*"""), "")
        // Remove bold (**text**)
        .replace(Regex("""\*\*(.*?)\*\*"""), "$1")
        // Remove italic (*text*)
        .replace(Regex("""\*(.*?)\*"""), "$1")
        // Remove strikethrough (~~text~~)
        .replace(Regex("""~~(.*?)~~"""), "$1")
        // Remove inline code (`code`)
        .replace(Regex("""`([^`]*)`"""), "$1")
        // Remove images (![alt](url))
        .replace(Regex("""!$\begin:math:display$.*?$\end:math:display$$\begin:math:text$.*?$\end:math:text$"""), "")
        // Remove links ([text](url))
        .replace(Regex("""\[.*?]$\begin:math:text$.*?$\end:math:text$"""), "")
        // Remove horizontal rules (---, ***, ___)
        .replace(Regex("""(?m)^\s*[-*_]{3,}\s*$"""), "\n")
        // Remove unordered list markers (- item, * item)
        .replace(Regex("""(?m)^\s*[-*+]\s+"""), " - ")
        // Remove ordered list markers (1. item, 2. item)
        .replace(Regex("""(?m)^\s*\d+\.\s+"""), " - ")
        // Replace multiple newlines with a single newline
        .replace(Regex("""\n{2,}"""), "\n\n")
        // Trim each line
        .lines()
        .joinToString("\n") { it.trim() }