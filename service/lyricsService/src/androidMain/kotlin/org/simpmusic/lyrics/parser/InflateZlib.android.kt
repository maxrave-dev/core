package org.simpmusic.lyrics.parser

import java.io.IOException
import java.util.zip.InflaterInputStream

internal actual fun inflateZlib(packed: ByteArray): ByteArray? =
    try {
        InflaterInputStream(packed.inputStream()).use { it.readBytes() }
    } catch (_: IOException) {
        null
    }
