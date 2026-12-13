package org.simpmusic.lyrics.parser

/** Far above any song's lyrics. A file that unpacks to more is not one, and is not worth the memory. */
internal const val MAX_INFLATED_BYTES = 2 * 1024 * 1024

/** The bytes behind a zlib stream, or null when [packed] is not one or holds more than [MAX_INFLATED_BYTES]. */
internal expect fun inflateZlib(packed: ByteArray): ByteArray?
