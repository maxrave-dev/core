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

package com.maxrave.data.player

import com.maxrave.data.io.fileSystem
import com.maxrave.logger.Logger
import okio.Path
import okio.use

/**
 * YouTube's audio is fragmented MP4 that still writes the whole length into mvhd, tkhd and mdhd.
 * AVFoundation adds that to the length of the fragments themselves, so a 3:27 track plays as 6:55. A
 * cached itag 141 file showed 207.4 s in all three boxes and in its sidx, 414.8 s from AVFoundation, and
 * 207.4 s once the three are zeroed — the value a fragmented file is meant to carry there, since its
 * length lives in the fragments. ExoPlayer and mpv read the fragments and never notice.
 *
 * Zeroes them in [bytes] when its moov describes fragments (holds an mvex); returns whether it changed.
 * [bytes] must start at the beginning of the file; the moov sits right after the ftyp.
 */
internal fun zeroFragmentedDurations(bytes: ByteArray): Boolean {
    val moov = findBox(bytes, 0, bytes.size, "moov") ?: return false
    if (findBox(bytes, moov.first + 8, moov.second, "mvex") == null) return false
    var changed = false

    fun walk(
        from: Int,
        to: Int,
    ) {
        var at = from
        while (at + 8 <= to) {
            val size = readUInt32(bytes, at)
            if (size < 8 || at + size > to) return
            val end = (at + size).toInt()
            val v1 = at + 8 < end && bytes[at + 8].toInt() == 1
            when (bytes.decodeToString(at + 4, at + 8)) {
                "moov", "trak", "mdia" -> walk(at + 8, end)
                "mvhd", "mdhd" -> changed = zero(bytes, at + if (v1) 32 else 24, if (v1) 8 else 4, end) || changed
                "tkhd" -> changed = zero(bytes, at + if (v1) 36 else 28, if (v1) 8 else 4, end) || changed
            }
            at = end
        }
    }
    walk(moov.first + 8, moov.second)
    return changed
}

/** Repairs a file on disk in place: the moov is in its first few kilobytes. Cheap when already repaired. */
internal fun repairFragmentedDurations(path: Path) {
    runCatching {
        fileSystem().openReadWrite(path).use { handle ->
            val head = ByteArray(minOf(handle.size(), HEAD_BYTES).toInt())
            val read = handle.read(0, head, 0, head.size)
            if (read > 0 && zeroFragmentedDurations(head)) handle.write(0, head, 0, read)
        }
    }.onFailure { Logger.w(TAG, "Could not repair the durations of $path: ${it.message}") }
}

private fun findBox(
    bytes: ByteArray,
    from: Int,
    to: Int,
    type: String,
): Pair<Int, Int>? {
    var at = from
    while (at + 8 <= to) {
        val size = readUInt32(bytes, at)
        if (size < 8) return null
        if (bytes.decodeToString(at + 4, at + 8) == type) return at to minOf(to.toLong(), at + size).toInt()
        at = (at + size).takeIf { it <= to }?.toInt() ?: return null
    }
    return null
}

private fun readUInt32(
    bytes: ByteArray,
    at: Int,
): Long = (0 until 4).fold(0L) { value, i -> (value shl 8) or (bytes[at + i].toLong() and 0xff) }

private fun zero(
    bytes: ByteArray,
    at: Int,
    count: Int,
    boxEnd: Int,
): Boolean {
    if (at + count > boxEnd || (at until at + count).all { bytes[it].toInt() == 0 }) return false
    bytes.fill(0, at, at + count)
    return true
}

private const val TAG = "FragmentedMp4"
private const val HEAD_BYTES = 64L * 1024
