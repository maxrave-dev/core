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

package com.maxrave.data.player.engine

import com.maxrave.data.io.fileSystem
import okio.FileHandle
import okio.Path

/** One audio file read by absolute offset: a cached or downloaded file, or one still being fetched. */
internal interface AudioByteSource {
    /** The file's size; waits for it while the file is still being fetched. */
    suspend fun length(): Long

    /** Up to [count] bytes from [offset], fewer only at the end of the file. Waits for bytes still on their way. */
    suspend fun read(
        offset: Long,
        count: Int,
    ): ByteArray

    fun close()
}

internal class FileByteSource(
    path: Path,
) : AudioByteSource {
    private val handle: FileHandle = fileSystem().openReadOnly(path)

    override suspend fun length(): Long = handle.size()

    override suspend fun read(
        offset: Long,
        count: Int,
    ): ByteArray {
        val wanted = minOf(count.toLong(), handle.size() - offset).coerceAtLeast(0).toInt()
        val out = ByteArray(wanted)
        var done = 0
        while (done < wanted) {
            val read = handle.read(offset + done, out, done, wanted - done)
            if (read <= 0) break
            done += read
        }
        return if (done == wanted) out else out.copyOf(done)
    }

    override fun close() = handle.close()
}

/** The audio track of a fragmented MP4, from its moov. Times are in [timescale] units. */
internal class Fmp4Track(
    val timescale: Long,
    /** The esds contents after its version and flags: the magic cookie AudioConverter decodes AAC with. */
    val cookie: ByteArray,
    /** Where playback starts, from the edit list: the encoder's priming, skipped. */
    val mediaTime: Long,
    val defaultDuration: Int,
    val defaultSize: Int,
)

/** A moof, and the decode time of its first sample. */
internal class Fmp4Fragment(
    val offset: Long,
    val time: Long,
)

internal class Fmp4Sample(
    val offset: Long,
    val size: Int,
    val time: Long,
    val duration: Int,
)

internal class Fmp4Index(
    val track: Fmp4Track,
    val fragments: List<Fmp4Fragment>,
    val durationMs: Long,
)

/**
 * Reads the moov and the fragment list. YouTube's DASH audio carries a sidx ahead of its first moof,
 * which gives every fragment's offset and time without reading them; without one, every moof is read.
 * Sample offsets are worked out from the moof and its tfhd, so a file whose fragments carry absolute
 * base offsets reads the same as one whose offsets start at each moof.
 */
internal suspend fun readFmp4Index(source: AudioByteSource): Fmp4Index {
    val length = source.length()
    var offset = 0L
    var track: Fmp4Track? = null
    var fromSidx: Pair<List<Fmp4Fragment>, Long>? = null
    var firstMoof = -1L
    while (offset + 8 <= length) {
        val header = boxHeader(source, offset, length) ?: break
        when (header.type) {
            "moov" -> track = parseMoov(source.read(offset, header.size.toInt()))
            "sidx" -> track?.let { fromSidx = parseSidx(source.read(offset, header.size.toInt()), offset + header.size, it) }
            "moof" -> firstMoof = offset
        }
        if (firstMoof >= 0) break
        offset += header.size
    }
    val audio = track ?: error("No audio track in this file")
    if (firstMoof < 0) error("Not a fragmented MP4")
    fromSidx?.let { (fragments, durationMs) -> if (fragments.isNotEmpty()) return Fmp4Index(audio, fragments, durationMs) }

    val fragments = mutableListOf<Fmp4Fragment>()
    var endTime = 0L
    offset = firstMoof
    while (offset + 8 <= length) {
        val header = boxHeader(source, offset, length) ?: break
        if (header.type == "moof") {
            val samples = parseMoof(source.read(offset, header.size.toInt()), offset, audio)
            samples.firstOrNull()?.let { fragments += Fmp4Fragment(offset, it.time) }
            samples.lastOrNull()?.let { endTime = it.time + it.duration }
        }
        offset += header.size
    }
    return Fmp4Index(audio, fragments, ((endTime - audio.mediaTime) * 1000 / audio.timescale).coerceAtLeast(0))
}

/** The samples of the fragment whose moof starts at [offset], with absolute file offsets. */
internal suspend fun readFragment(
    source: AudioByteSource,
    offset: Long,
    track: Fmp4Track,
): List<Fmp4Sample> {
    val header = boxHeader(source, offset, source.length()) ?: return emptyList()
    if (header.type != "moof") return emptyList()
    return parseMoof(source.read(offset, header.size.toInt()), offset, track)
}

private class BoxHeader(
    val type: String,
    val size: Long,
)

private suspend fun boxHeader(
    source: AudioByteSource,
    offset: Long,
    length: Long,
): BoxHeader? {
    val bytes = source.read(offset, 16)
    if (bytes.size < 8) return null
    var size = bytes.u32(0)
    if (size == 1L) size = if (bytes.size >= 16) bytes.u64(8) else return null
    if (size == 0L) size = length - offset
    if (size < 8) return null
    return BoxHeader(bytes.decodeToString(4, 8), size)
}

private class Box(
    val type: String,
    val start: Int,
    val end: Int,
    val body: Int,
)

/** The boxes laid end to end in [from, to) of this array. */
private fun ByteArray.boxes(
    from: Int,
    to: Int,
): List<Box> {
    val out = mutableListOf<Box>()
    var at = from
    while (at + 8 <= to) {
        var size = u32(at)
        var header = 8
        if (size == 1L && at + 16 <= to) {
            size = u64(at + 8)
            header = 16
        }
        if (size == 0L) size = (to - at).toLong()
        if (size < header || at + size > to) break
        out += Box(decodeToString(at + 4, at + 8), at, (at + size).toInt(), at + header)
        at += size.toInt()
    }
    return out
}

private fun ByteArray.child(
    box: Box,
    type: String,
): Box? = boxes(box.body, box.end).firstOrNull { it.type == type }

private fun parseMoov(bytes: ByteArray): Fmp4Track {
    val moov = bytes.boxes(0, bytes.size).first { it.type == "moov" }
    var timescale = 0L
    var cookie: ByteArray? = null
    var mediaTime = 0L
    var defaultDuration = 0
    var defaultSize = 0
    for (box in bytes.boxes(moov.body, moov.end)) {
        when (box.type) {
            "trak" -> {
                if (cookie != null) continue
                val mdia = bytes.child(box, "mdia") ?: continue
                val mdhd = bytes.child(mdia, "mdhd") ?: continue
                val stbl = bytes.child(mdia, "minf")?.let { bytes.child(it, "stbl") } ?: continue
                val stsd = bytes.child(stbl, "stsd") ?: continue
                // stsd: version/flags and entry count, then the sample entries.
                val entry = bytes.boxes(stsd.body + 8, stsd.end).firstOrNull { it.type == "mp4a" } ?: continue
                // An mp4a sample entry: 28 bytes of fields (16 and 36 more for QuickTime versions 1 and 2), then its children.
                val version = bytes.u16(entry.body + 8)
                val children = entry.body + 28 + if (version == 1) 16 else if (version == 2) 36 else 0
                val esds = bytes.boxes(children, entry.end).firstOrNull { it.type == "esds" } ?: continue
                cookie = bytes.copyOfRange(esds.body + 4, esds.end)
                timescale = bytes.u32(mdhd.body + if (bytes[mdhd.body].toInt() == 1) 20 else 12)
                bytes.child(box, "edts")?.let { bytes.child(it, "elst") }?.let { elst ->
                    val v1 = bytes[elst.body].toInt() == 1
                    val count = bytes.u32(elst.body + 4).toInt()
                    var at = elst.body + 8
                    // The first entry that is not an empty edit (media_time -1).
                    for (i in 0 until count) {
                        val time = if (v1) bytes.u64(at + 8) else bytes.u32(at + 4).toInt().toLong()
                        at += if (v1) 20 else 12
                        if (time >= 0) {
                            mediaTime = time
                            break
                        }
                    }
                }
            }
            "mvex" ->
                bytes.child(box, "trex")?.let {
                    defaultDuration = bytes.u32(it.body + 12).toInt()
                    defaultSize = bytes.u32(it.body + 16).toInt()
                }
        }
    }
    if (cookie == null || timescale <= 0) error("No AAC audio track in this file")
    return Fmp4Track(timescale, cookie, mediaTime, defaultDuration, defaultSize)
}

/** The fragments a sidx lists, and the length they add up to; empty when it points at further sidx boxes. */
private fun parseSidx(
    bytes: ByteArray,
    end: Long,
    track: Fmp4Track,
): Pair<List<Fmp4Fragment>, Long> {
    val v1 = bytes[8].toInt() == 1
    var at = 8 + 4 + 4
    val timescale = bytes.u32(at)
    at += 4
    var time = if (v1) bytes.u64(at) else bytes.u32(at)
    at += if (v1) 8 else 4
    var offset = end + if (v1) bytes.u64(at) else bytes.u32(at)
    at += (if (v1) 8 else 4) + 2
    val count = bytes.u16(at)
    at += 2
    if (timescale <= 0) return emptyList<Fmp4Fragment>() to 0L
    val fragments = ArrayList<Fmp4Fragment>(count)
    var total = 0L
    for (i in 0 until count) {
        if (at + 12 > bytes.size) break
        val reference = bytes.u32(at)
        if (reference ushr 31 == 1L) return emptyList<Fmp4Fragment>() to 0L
        val duration = bytes.u32(at + 4)
        fragments += Fmp4Fragment(offset, time * track.timescale / timescale)
        offset += reference and 0x7fff_ffffL
        time += duration
        total += duration
        at += 12
    }
    return fragments to total * 1000 / timescale
}

private fun parseMoof(
    bytes: ByteArray,
    moofOffset: Long,
    track: Fmp4Track,
): List<Fmp4Sample> {
    val moof = bytes.boxes(0, bytes.size).firstOrNull { it.type == "moof" } ?: return emptyList()
    val out = mutableListOf<Fmp4Sample>()
    // Without a base offset in its tfhd, a traf's data starts at the moof (for the first) or where the last ended.
    var nextData = moofOffset
    for (traf in bytes.boxes(moof.body, moof.end)) {
        if (traf.type != "traf") continue
        var base = nextData
        var defaultDuration = track.defaultDuration
        var defaultSize = track.defaultSize
        var time = 0L
        var runData = -1L
        for (box in bytes.boxes(traf.body, traf.end)) {
            val flags = bytes.u32(box.body).toInt() and 0xffffff
            var at = box.body + 4
            when (box.type) {
                "tfhd" -> {
                    at += 4
                    if (flags and 0x1 != 0) {
                        base = bytes.u64(at)
                        at += 8
                    } else if (flags and 0x20000 != 0) {
                        base = moofOffset
                    }
                    if (flags and 0x2 != 0) at += 4
                    if (flags and 0x8 != 0) {
                        defaultDuration = bytes.u32(at).toInt()
                        at += 4
                    }
                    if (flags and 0x10 != 0) defaultSize = bytes.u32(at).toInt()
                }
                "tfdt" -> time = if (bytes[box.body].toInt() == 1) bytes.u64(at) else bytes.u32(at)
                "trun" -> {
                    val count = bytes.u32(at).toInt()
                    at += 4
                    var data = if (runData >= 0) runData else base
                    if (flags and 0x1 != 0) {
                        data = base + bytes.u32(at).toInt()
                        at += 4
                    }
                    if (flags and 0x4 != 0) at += 4
                    for (i in 0 until count) {
                        var duration = defaultDuration
                        var size = defaultSize
                        if (flags and 0x100 != 0) {
                            duration = bytes.u32(at).toInt()
                            at += 4
                        }
                        if (flags and 0x200 != 0) {
                            size = bytes.u32(at).toInt()
                            at += 4
                        }
                        if (flags and 0x400 != 0) at += 4
                        if (flags and 0x800 != 0) at += 4
                        out += Fmp4Sample(data, size, time, duration)
                        data += size
                        time += duration
                    }
                    runData = data
                }
            }
        }
        if (runData >= 0) nextData = runData
    }
    return out
}

private fun ByteArray.u8(at: Int): Int = this[at].toInt() and 0xff

private fun ByteArray.u16(at: Int): Int = (u8(at) shl 8) or u8(at + 1)

private fun ByteArray.u32(at: Int): Long = (0 until 4).fold(0L) { value, i -> (value shl 8) or u8(at + i).toLong() }

private fun ByteArray.u64(at: Int): Long = (0 until 8).fold(0L) { value, i -> (value shl 8) or u8(at + i).toLong() }
