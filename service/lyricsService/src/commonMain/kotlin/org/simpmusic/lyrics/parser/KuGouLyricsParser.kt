package org.simpmusic.lyrics.parser

/** A KuGou file (KRC): word times, and the names of the recording it was made for. */
internal class KuGouLyricsFile(
    val title: String,
    val artist: String,
    val lines: List<SungLine>,
)

/** Null when [file] is not a KRC. It is zlib data behind a four-byte mark and a fixed 16-byte mask. */
internal fun parseKuGouFile(file: ByteArray): KuGouLyricsFile? {
    if (file.size <= KRC_MARK.length || file.decodeToString(0, KRC_MARK.length) != KRC_MARK) return null
    val packed = ByteArray(file.size - KRC_MARK.length) { i -> (file[i + KRC_MARK.length].toInt() xor KRC_MASK[i % KRC_MASK.size]).toByte() }
    return inflateZlib(packed)?.decodeToString()?.let(::parseKuGouText)
}

/** Lines read `[start,length]<offset,length,0>word<offset,length,0>word`, in milliseconds, the offsets from the line's start. */
internal fun parseKuGouText(text: String): KuGouLyricsFile {
    fun tag(name: String) = Regex("\\[$name:([^\\]]*)\\]").find(text)?.groupValues?.get(1)?.trim().orEmpty()
    val lines =
        text.lines().mapNotNull { raw ->
            val head = KRC_LINE.find(raw) ?: return@mapNotNull null
            val start = head.groupValues[1].toLongOrNull() ?: return@mapNotNull null
            val length = head.groupValues[2].toLongOrNull() ?: return@mapNotNull null
            val words = KRC_WORD.findAll(raw, head.range.last + 1).toList()
            val pieces = words.map { word -> TimedPiece(start + (word.groupValues[1].toLongOrNull() ?: 0L), word.groupValues[3]) }
            // KuGou's line can run on to the next one too. The sung pieces say where the singing stops, so the
            // reader does not keep lighting the last word through the pause: the latest start plus length.
            val sungEnd =
                pieces.indices
                    .filter { pieces[it].text.isNotBlank() }
                    .mapNotNull { i -> words[i].groupValues[2].toLongOrNull()?.let { pieces[i].startMs + it } }
                    .maxOrNull()
            SungLine(start, sungLineEnd(start, start + length, sungEnd), pieces)
        }
    return KuGouLyricsFile(title = tag("ti"), artist = tag("ar"), lines = lines)
}

private const val KRC_MARK = "krc1"
private val KRC_MASK = intArrayOf(64, 71, 97, 119, 94, 50, 116, 71, 81, 54, 49, 45, 206, 210, 110, 105)
private val KRC_LINE = Regex("^\\[(\\d+),(\\d+)\\]")
private val KRC_WORD = Regex("<(\\d+),(\\d+),-?\\d+>([^<]*)")
