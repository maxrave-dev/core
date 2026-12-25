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

package org.simpmusic.lyrics.romanization

import com.atilika.kuromoji.ipadic.Tokenizer
import com.maxrave.logger.Logger
import net.sourceforge.pinyin4j.PinyinHelper
import net.sourceforge.pinyin4j.format.HanyuPinyinCaseType
import net.sourceforge.pinyin4j.format.HanyuPinyinOutputFormat
import net.sourceforge.pinyin4j.format.HanyuPinyinToneType
import net.sourceforge.pinyin4j.format.HanyuPinyinVCharType
import java.lang.ref.SoftReference

private const val TAG = "PlatformRomanizer"

/**
 * Japanese and Chinese romanization on the JVM — the same on the Android and desktop
 * targets, because both libraries are ordinary Java with no platform code. Only the headless
 * desktop server lets go of the Japanese dictionary again.
 *
 * The file is duplicated rather than shared through an intermediate source set: this module
 * declares its targets one by one with no android/jvm group, and inventing that hierarchy is a
 * Gradle change nobody can verify without a full build. Two identical 40-line files is the
 * cheaper mistake.
 */
internal actual object PlatformRomanizer {
    // Loading the ipadic dictionary costs real time and memory, so it happens on first use —
    // never at startup, since most listeners never play a Japanese track. It is 45 MB of heap, so
    // where the property below is set the garbage collector may take it back some minutes after the
    // last Japanese line, and it is read once more when the next one comes. An app that reads lines
    // on its UI thread leaves the property alone, or its window would stall again. Null, logged once, when the
    // dictionary cannot be read: the classpath does not change while the app runs, so trying again on
    // every line would only repeat the failure. A release build whose ProGuard renamed kuromoji
    // failed here without a word (see proguard-desktop-rules.pro).
    private val mayLeave = System.getProperty("simpmusic.japanese-dictionary-may-leave") == "true"
    private var loaded = SoftReference<Tokenizer>(null)
    private var held: Tokenizer? = null
    private var unreadable = false

    @Synchronized
    private fun tokenizer(): Tokenizer? {
        if (unreadable) return null
        // `held` has to be read: ProGuard leaves out a field that is only written, and the reference with it.
        return held ?: loaded.get() ?: runCatching { Tokenizer() }
            .onSuccess {
                loaded = SoftReference(it)
                if (!mayLeave) held = it
            }
            .onFailure {
                unreadable = true
                Logger.w(TAG, "Japanese dictionary could not be loaded: $it")
            }.getOrNull()
    }

    actual fun japanese(line: String): String? {
        val tokenizer = tokenizer() ?: return null
        return runCatching {
            val reading =
                buildString {
                    tokenizer.tokenize(line).forEach { token ->
                        // getReading() is katakana, and "*" is kuromoji's way of saying it does not
                        // know the word — Latin text, numbers, or a name outside the dictionary.
                        // Falling back to the surface form keeps those readable instead of printing
                        // an asterisk into the lyrics.
                        val katakana = token.reading
                        if (katakana.isNullOrEmpty() || katakana == "*") append(token.surface) else append(katakana)
                    }
                }
            KanaRomanizer.romanize(reading)
        }.getOrNull()
    }

    actual fun chinese(line: String): String? =
        runCatching {
            // WITH_TONE_MARK is the reason for the other two settings, not a free choice: pinyin4j
            // throws BadHanyuPinyinOutputFormatCombination if tone marks are asked for while
            // vCharType is anything but WITH_U_UNICODE. That exception is the single most common
            // way this library is mis-wired.
            val format =
                HanyuPinyinOutputFormat().apply {
                    caseType = HanyuPinyinCaseType.LOWERCASE
                    toneType = HanyuPinyinToneType.WITH_TONE_MARK
                    vCharType = HanyuPinyinVCharType.WITH_U_UNICODE
                }
            buildString {
                line.forEach { char ->
                    // isHan(), not the library's own predicate: the same test the script detector
                    // upstream already used, so the two can never disagree about what is Chinese.
                    if (char.isHan()) {
                        // A heteronym returns several readings and the array is NOT ranked, so the
                        // first is a guess. Disambiguating properly needs the surrounding word,
                        // which per-character lookup cannot see — the limitation the issue calls
                        // out, and one no character-level library escapes.
                        val readings = PinyinHelper.toHanyuPinyinStringArray(char, format)
                        if (readings.isNullOrEmpty()) {
                            append(char)
                        } else {
                            // Syllables are separated, the way pinyin is written. Without it
                            // 你好 reads as one word rather than two.
                            if (isNotEmpty() && last() != ' ') append(' ')
                            append(readings.first())
                            append(' ')
                        }
                    } else {
                        append(char)
                    }
                }
            }.replace(Regex(" {2,}"), " ").trim()
        }.getOrNull()
}
