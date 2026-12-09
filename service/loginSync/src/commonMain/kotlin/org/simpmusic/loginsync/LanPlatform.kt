package org.simpmusic.loginsync

/** Cryptographically strong random bytes. */
internal expect fun secureRandomBytes(size: Int): ByteArray

internal expect fun gzipBytes(plain: ByteArray): ByteArray

/** Null when [packed] inflates past [maxPlainBytes]. */
internal expect fun gunzipBytes(
    packed: ByteArray,
    maxPlainBytes: Int,
): ByteArray?

/**
 * Sends [payload] to every address in [destinations] on [port] and hands each reply, with the
 * address it came from, to [answer] until one returns non-null or the listening window ends.
 */
internal expect suspend fun udpProbe(
    payload: ByteArray,
    destinations: List<String>,
    port: Int,
    answer: (data: ByteArray, host: String) -> LocatedDesktop?,
): LocatedDesktop?

/** This device's IPv4 addresses on networks a computer could share (no cellular, VPN or tunnel). */
internal expect fun lanOwnAddresses(): List<String>

internal expect fun lanBroadcastAddresses(): List<String>
