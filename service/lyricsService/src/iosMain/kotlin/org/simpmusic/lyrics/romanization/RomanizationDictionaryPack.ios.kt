package org.simpmusic.lyrics.romanization

/**
 * iOS reads Japanese with the system's own analyzer (CFStringTokenizer in PlatformRomanizer.ios.kt),
 * so there is no dictionary to download. Reporting ready keeps the settings screen from offering a
 * download that could not change anything.
 */
actual object RomanizationDictionaryPack {
    actual fun configure(directoryPath: String) {
        // The system analyzer needs no dictionary on disk.
    }

    actual fun isReady(): Boolean = true

    actual suspend fun download(): Result<Unit> = Result.success(Unit)
}
