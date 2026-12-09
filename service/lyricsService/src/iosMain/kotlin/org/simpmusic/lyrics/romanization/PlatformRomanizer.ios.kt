@file:OptIn(ExperimentalForeignApi::class)
@file:Suppress("CAST_NEVER_SUCCEEDS", "UNCHECKED_CAST")

package org.simpmusic.lyrics.romanization

import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.useContents
import platform.CoreFoundation.CFLocaleRef
import platform.CoreFoundation.CFRangeMake
import platform.CoreFoundation.CFRelease
import platform.CoreFoundation.CFStringGetLength
import platform.CoreFoundation.CFStringRef
import platform.CoreFoundation.CFStringTokenizerAdvanceToNextToken
import platform.CoreFoundation.CFStringTokenizerCopyCurrentTokenAttribute
import platform.CoreFoundation.CFStringTokenizerCreate
import platform.CoreFoundation.CFStringTokenizerGetCurrentTokenRange
import platform.CoreFoundation.CFStringTokenizerRef
import platform.CoreFoundation.kCFStringTokenizerAttributeLatinTranscription
import platform.CoreFoundation.kCFStringTokenizerTokenNone
import platform.CoreFoundation.kCFStringTokenizerUnitWordBoundary
import platform.Foundation.CFBridgingRelease
import platform.Foundation.CFBridgingRetain
import platform.Foundation.NSLocale
import platform.Foundation.NSString
import platform.Foundation.NSStringTransformLatinToKatakana
import platform.Foundation.NSStringTransformMandarinToLatin
import platform.Foundation.stringByApplyingTransform

/**
 * iOS needs no bundled analyzer: CoreFoundation's tokenizer carries Apple's Japanese morphological
 * analysis, and ICU's Mandarin→Latin transform gives pinyin with tone marks.
 *
 * Japanese follows the Android path (PlatformRomanizer.android.kt): a katakana reading per word,
 * the surface form where there is none, then the shared [KanaRomanizer] over the whole line, so both
 * platforms romanize kana by the same rules. CFStringTokenizer only offers a Latin transcription,
 * written with macrons (tōkyō), so it is turned back into kana first: ō → ou, ū → uu and so on, the
 * spelling kuromoji's readings give KanaRomanizer for the long vowels kanji words mostly carry.
 */
internal actual object PlatformRomanizer {
    actual fun japanese(line: String): String? {
        if (line.isEmpty()) return line
        return runCatching {
            val source = CFBridgingRetain(line as NSString) as CFStringRef? ?: return null
            val locale = CFBridgingRetain(NSLocale(localeIdentifier = "ja")) as CFLocaleRef?
            try {
                val tokenizer =
                    CFStringTokenizerCreate(
                        null,
                        source,
                        CFRangeMake(0, CFStringGetLength(source)),
                        kCFStringTokenizerUnitWordBoundary,
                        locale,
                    ) ?: return null
                try {
                    val reading =
                        buildString {
                            var cursor = 0
                            while (CFStringTokenizerAdvanceToNextToken(tokenizer) != kCFStringTokenizerTokenNone) {
                                val (start, length) =
                                    CFStringTokenizerGetCurrentTokenRange(tokenizer).useContents {
                                        location.toInt() to length.toInt()
                                    }
                                if (start < cursor || start + length > line.length) continue
                                // Spaces and punctuation between words are not tokens; keep them as written.
                                if (start > cursor) append(line, cursor, start)
                                val surface = line.substring(start, start + length)
                                append(if (surface.needsReading()) surface.katakanaReading(tokenizer) ?: surface else surface)
                                cursor = start + length
                            }
                            if (cursor < line.length) append(line, cursor, line.length)
                        }
                    KanaRomanizer.romanize(reading)
                } finally {
                    CFRelease(tokenizer)
                }
            } finally {
                CFRelease(source)
                locale?.let { CFRelease(it) }
            }
        }.getOrNull()
    }

    actual fun chinese(line: String): String? =
        runCatching {
            // Same output shape as pinyin4j on Android: tone marks, syllables separated by single spaces.
            (line as NSString)
                .stringByApplyingTransform(NSStringTransformMandarinToLatin, false)
                ?.replace(Regex(" {2,}"), " ")
                ?.trim()
        }.getOrNull()

    /** Kanji needs a reading; kana is romanized as written, and Latin text or digits stay as they are. */
    private fun String.needsReading(): Boolean = any { it in '一'..'鿿' || it in '㐀'..'䶿' || it == '々' }

    private fun String.katakanaReading(tokenizer: CFStringTokenizerRef): String? {
        val latin =
            CFBridgingRelease(CFStringTokenizerCopyCurrentTokenAttribute(tokenizer, kCFStringTokenizerAttributeLatinTranscription))
                as? String ?: return null
        val spelled =
            latin
                .lowercase()
                .replace("ā", "aa")
                .replace("ī", "ii")
                .replace("ū", "uu")
                .replace("ē", "ei")
                .replace("ō", "ou")
                .replace("â", "aa")
                .replace("î", "ii")
                .replace("û", "uu")
                .replace("ê", "ei")
                .replace("ô", "ou")
        return (spelled as NSString).stringByApplyingTransform(NSStringTransformLatinToKatakana, false)?.takeIf { it.isNotBlank() }
    }
}
