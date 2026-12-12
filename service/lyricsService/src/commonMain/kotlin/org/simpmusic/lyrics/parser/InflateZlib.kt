package org.simpmusic.lyrics.parser

/** The bytes behind a zlib stream, or null when [packed] is not one. */
internal expect fun inflateZlib(packed: ByteArray): ByteArray?
