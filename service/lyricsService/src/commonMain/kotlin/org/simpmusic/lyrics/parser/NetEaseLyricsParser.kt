package org.simpmusic.lyrics.parser

/**
 * NetEase's word-timed form (YRC): `[start,length](start,length,0)word(start,length,0)word`, every time in
 * milliseconds from the start of the song. Brackets in the text itself ("(Ooh)") are left alone.
 */
internal fun parseNetEaseWords(text: String): List<SungLine> =
    text.lines().mapNotNull { raw ->
        val head = YRC_LINE.find(raw) ?: return@mapNotNull null
        val start = head.groupValues[1].toLongOrNull() ?: return@mapNotNull null
        val length = head.groupValues[2].toLongOrNull() ?: return@mapNotNull null
        val stamps = YRC_STAMP.findAll(raw, head.range.last + 1).toList()
        val pieces =
            stamps.mapIndexed { index, stamp ->
                val end = stamps.getOrNull(index + 1)?.range?.first ?: raw.length
                TimedPiece(stamp.groupValues[1].toLongOrNull() ?: start, raw.substring(stamp.range.last + 1, end))
            }
        SungLine(start, start + length, pieces)
    }

/**
 * Plain LRC. NetEase writes two or three digits after the dot, or whole seconds, sometimes adds "-1" to a time
 * (`[00:00.00-1]`), and may put several times before one line when it repeats.
 */
internal fun parseNetEaseLines(text: String): List<SungLine> =
    text
        .lines()
        .flatMap { raw ->
            val line = raw.trim()
            val starts = ArrayList<Long>()
            var offset = 0
            while (true) {
                val stamp = LRC_STAMP.find(line, offset)?.takeIf { it.range.first == offset } ?: break
                val (minutes, seconds, fraction) = stamp.destructured
                starts.add(minutes.toLong() * 60_000L + seconds.toLong() * 1_000L + fraction.padEnd(3, '0').toLong())
                offset = stamp.range.last + 1
            }
            val words = line.substring(offset).trim()
            starts.map { start -> SungLine(start, 0L, listOf(TimedPiece(start, words))) }
        }.sortedBy { it.startMs }

private val YRC_LINE = Regex("^\\[(\\d+),(\\d+)\\]")
private val YRC_STAMP = Regex("\\((\\d+),\\d+,-?\\d+\\)")
private val LRC_STAMP = Regex("\\[(\\d{1,3}):(\\d{2})(?:[.:](\\d{1,3}))?(?:-\\d+)?\\]")
