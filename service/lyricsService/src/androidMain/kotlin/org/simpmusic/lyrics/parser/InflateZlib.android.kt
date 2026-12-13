package org.simpmusic.lyrics.parser

import java.io.ByteArrayOutputStream
import java.io.IOException
import java.util.zip.InflaterInputStream

internal actual fun inflateZlib(packed: ByteArray): ByteArray? =
    try {
        InflaterInputStream(packed.inputStream()).use { input ->
            val plain = ByteArrayOutputStream()
            val chunk = ByteArray(64 * 1024)
            var read = input.read(chunk)
            while (read >= 0 && plain.size() <= MAX_INFLATED_BYTES) {
                plain.write(chunk, 0, read)
                read = input.read(chunk)
            }
            plain.toByteArray().takeIf { it.size <= MAX_INFLATED_BYTES }
        }
    } catch (_: IOException) {
        null
    }
