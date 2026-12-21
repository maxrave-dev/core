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

@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class, kotlinx.cinterop.UnsafeNumber::class)

package org.simpmusic.loginsync

import kotlinx.cinterop.CPointer
import kotlinx.cinterop.UByteVar
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.alloc
import kotlinx.cinterop.allocPointerTo
import kotlinx.cinterop.convert
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.pointed
import kotlinx.cinterop.ptr
import kotlinx.cinterop.reinterpret
import kotlinx.cinterop.sizeOf
import kotlinx.cinterop.toKString
import kotlinx.cinterop.ULongVar
import kotlinx.cinterop.usePinned
import kotlinx.cinterop.value
import platform.CoreCrypto.CCCrypt
import platform.CoreCrypto.kCCAlgorithmAES
import platform.CoreCrypto.kCCEncrypt
import platform.CoreCrypto.kCCOptionECBMode
import platform.CoreCrypto.kCCSuccess
import platform.Security.SecRandomCopyBytes
import platform.Security.kSecRandomDefault
import platform.darwin.freeifaddrs
import platform.darwin.getifaddrs
import platform.darwin.ifaddrs
import platform.posix.AF_INET
import platform.posix.IFF_LOOPBACK
import platform.posix.IFF_UP
import platform.posix.sockaddr_in
import platform.zlib.Z_DEFAULT_STRATEGY
import platform.zlib.Z_DEFLATED
import platform.zlib.Z_FINISH
import platform.zlib.Z_NO_FLUSH
import platform.zlib.Z_OK
import platform.zlib.Z_STREAM_END
import platform.zlib.ZLIB_VERSION
import platform.zlib.deflate
import platform.zlib.deflateEnd
import platform.zlib.deflateInit2_
import platform.zlib.inflate
import platform.zlib.inflateEnd
import platform.zlib.inflateInit2_
import platform.zlib.z_stream

internal actual fun secureRandomBytes(size: Int): ByteArray {
    val bytes = ByteArray(size)
    if (size == 0) return bytes
    val status = bytes.usePinned { SecRandomCopyBytes(kSecRandomDefault, size.convert(), it.addressOf(0)) }
    check(status == 0) { "SecRandomCopyBytes failed: $status" }
    return bytes
}

/**
 * The same AES-256-GCM as javax.crypto's on Android and the Desktop (12-byte nonce, 128-bit tag), so
 * either side opens what the other sealed. CommonCrypto has no public GCM, so its AES block cipher runs
 * the counter mode and GHASH is computed here (NIST SP 800-38D).
 */
internal actual object LoginSyncCipher {
    private const val BLOCK = 16
    private const val TAG_BYTES = LoginSyncWire.TAG_BITS / 8

    actual fun newKey(): ByteArray = secureRandomBytes(LoginSyncWire.KEY_BYTES)

    actual fun seal(
        key: ByteArray,
        aad: ByteArray,
        plain: ByteArray,
    ): ByteArray {
        val nonce = secureRandomBytes(LoginSyncWire.NONCE_BYTES)
        val cipherText = ctr(key, nonce, plain)
        val tag = tag(key, nonce, aad, cipherText)
        return nonce + cipherText + tag
    }

    actual fun open(
        key: ByteArray,
        aad: ByteArray,
        sealed: ByteArray,
    ): ByteArray? {
        if (sealed.size < LoginSyncWire.NONCE_BYTES + TAG_BYTES) return null
        val nonce = sealed.copyOfRange(0, LoginSyncWire.NONCE_BYTES)
        val cipherText = sealed.copyOfRange(LoginSyncWire.NONCE_BYTES, sealed.size - TAG_BYTES)
        val tag = sealed.copyOfRange(sealed.size - TAG_BYTES, sealed.size)
        val expected = runCatching { tag(key, nonce, aad, cipherText) }.getOrNull() ?: return null
        // Constant time, so a forged tag learns nothing from how fast it was refused.
        var diff = 0
        for (i in tag.indices) diff = diff or (tag[i].toInt() xor expected[i].toInt())
        if (diff != 0) return null
        return ctr(key, nonce, cipherText)
    }

    private fun j0(nonce: ByteArray): ByteArray = nonce + byteArrayOf(0, 0, 0, 1)

    /** GCTR from inc32(J0): the keystream is AES over successive counter blocks. */
    private fun ctr(
        key: ByteArray,
        nonce: ByteArray,
        input: ByteArray,
    ): ByteArray {
        if (input.isEmpty()) return ByteArray(0)
        val blocks = (input.size + BLOCK - 1) / BLOCK
        val counters = ByteArray(blocks * BLOCK)
        val start = j0(nonce)
        var counter = 2L // inc32(J0) for a 96-bit nonce
        for (b in 0 until blocks) {
            start.copyInto(counters, b * BLOCK, 0, 12)
            val c = (counter + b) and 0xffffffffL
            counters[b * BLOCK + 12] = (c ushr 24).toByte()
            counters[b * BLOCK + 13] = (c ushr 16).toByte()
            counters[b * BLOCK + 14] = (c ushr 8).toByte()
            counters[b * BLOCK + 15] = c.toByte()
        }
        val stream = aes(key, counters)
        return ByteArray(input.size) { (input[it].toInt() xor stream[it].toInt()).toByte() }
    }

    private fun tag(
        key: ByteArray,
        nonce: ByteArray,
        aad: ByteArray,
        cipherText: ByteArray,
    ): ByteArray {
        val h = aes(key, ByteArray(BLOCK))
        val s = ghash(h, aad, cipherText)
        val e = aes(key, j0(nonce))
        return ByteArray(TAG_BYTES) { (e[it].toInt() xor s[it].toInt()).toByte() }
    }

    private fun aes(
        key: ByteArray,
        blocks: ByteArray,
    ): ByteArray {
        val out = ByteArray(blocks.size)
        val status =
            memScoped {
                val moved = alloc<ULongVar>()
                key.usePinned { k ->
                    blocks.usePinned { input ->
                        out.usePinned { output ->
                            CCCrypt(
                                kCCEncrypt,
                                kCCAlgorithmAES,
                                kCCOptionECBMode,
                                k.addressOf(0),
                                key.size.convert(),
                                null,
                                input.addressOf(0),
                                blocks.size.convert(),
                                output.addressOf(0),
                                out.size.convert(),
                                moved.ptr,
                            )
                        }
                    }
                }
            }
        check(status == kCCSuccess) { "AES failed: $status" }
        return out
    }

    private fun ghash(
        h: ByteArray,
        aad: ByteArray,
        cipherText: ByteArray,
    ): ByteArray {
        val hHigh = h.longAt(0)
        val hLow = h.longAt(8)
        var xHigh = 0L
        var xLow = 0L

        fun absorb(data: ByteArray) {
            var offset = 0
            while (offset < data.size) {
                val block = ByteArray(BLOCK)
                data.copyInto(block, 0, offset, minOf(offset + BLOCK, data.size))
                val (high, low) = multiply(xHigh xor block.longAt(0), xLow xor block.longAt(8), hHigh, hLow)
                xHigh = high
                xLow = low
                offset += BLOCK
            }
        }
        absorb(aad)
        absorb(cipherText)
        val (high, low) = multiply(xHigh xor (aad.size.toLong() * 8), xLow xor (cipherText.size.toLong() * 8), hHigh, hLow)
        return ByteArray(BLOCK).also {
            it.putLong(0, high)
            it.putLong(8, low)
        }
    }

    /** X·Y in GF(2^128) with GCM's bit order (the right-shift algorithm of SP 800-38D 6.3). */
    private fun multiply(
        xHigh: Long,
        xLow: Long,
        yHigh: Long,
        yLow: Long,
    ): Pair<Long, Long> {
        var zHigh = 0L
        var zLow = 0L
        var vHigh = yHigh
        var vLow = yLow
        for (i in 0 until 128) {
            val bit = if (i < 64) (xHigh ushr (63 - i)) and 1L else (xLow ushr (127 - i)) and 1L
            if (bit != 0L) {
                zHigh = zHigh xor vHigh
                zLow = zLow xor vLow
            }
            val carry = vLow and 1L
            vLow = (vLow ushr 1) or (vHigh shl 63)
            vHigh = vHigh ushr 1
            if (carry != 0L) vHigh = vHigh xor R
        }
        return zHigh to zLow
    }

    private const val R = -0x1f00000000000000L // 0xE1 followed by zeros

    private fun ByteArray.longAt(offset: Int): Long {
        var v = 0L
        for (i in 0 until 8) v = (v shl 8) or (this[offset + i].toLong() and 0xff)
        return v
    }

    private fun ByteArray.putLong(
        offset: Int,
        value: Long,
    ) {
        for (i in 0 until 8) this[offset + i] = (value ushr (56 - 8 * i)).toByte()
    }
}

internal actual fun gzipBytes(plain: ByteArray): ByteArray =
    memScoped {
        val stream = alloc<z_stream>()
        // windowBits 15 + 16: a gzip header and trailer, as GZIPOutputStream writes.
        check(deflateInit2_(stream.ptr, 6, Z_DEFLATED, 31, 8, Z_DEFAULT_STRATEGY, ZLIB_VERSION, sizeOf<z_stream>().toInt()) == Z_OK)
        val out = GrowingBytes(plain.size / 2 + 64)
        val chunk = ByteArray(64 * 1024)
        try {
            plain.usePinned { input ->
                stream.next_in = if (plain.isEmpty()) null else input.addressOf(0).reinterpret<UByteVar>()
                stream.avail_in = plain.size.convert()
                do {
                    chunk.usePinned { output ->
                        stream.next_out = output.addressOf(0).reinterpret<UByteVar>()
                        stream.avail_out = chunk.size.convert()
                        deflate(stream.ptr, Z_FINISH)
                    }
                    val produced = chunk.size - stream.avail_out.toInt()
                    out.append(chunk, produced)
                } while (stream.avail_out.toInt() == 0)
            }
        } finally {
            deflateEnd(stream.ptr)
        }
        out.toByteArray()
    }

internal actual fun gunzipBytes(
    packed: ByteArray,
    maxPlainBytes: Int,
): ByteArray? =
    memScoped {
        if (packed.isEmpty()) return@memScoped null
        val stream = alloc<z_stream>()
        if (inflateInit2_(stream.ptr, 31, ZLIB_VERSION, sizeOf<z_stream>().toInt()) != Z_OK) return@memScoped null
        val out = GrowingBytes(packed.size * 4)
        val chunk = ByteArray(64 * 1024)
        try {
            packed.usePinned { input ->
                stream.next_in = input.addressOf(0).reinterpret<UByteVar>()
                stream.avail_in = packed.size.convert()
                while (true) {
                    val status =
                        chunk.usePinned { output ->
                            stream.next_out = output.addressOf(0).reinterpret<UByteVar>()
                            stream.avail_out = chunk.size.convert()
                            inflate(stream.ptr, Z_NO_FLUSH)
                        }
                    val produced = chunk.size - stream.avail_out.toInt()
                    out.append(chunk, produced)
                    if (out.size > maxPlainBytes) return@memScoped null
                    if (status == Z_STREAM_END) break
                    if (status != Z_OK) return@memScoped null
                    if (produced == 0 && stream.avail_in.toInt() == 0) return@memScoped null
                }
            }
        } finally {
            inflateEnd(stream.ptr)
        }
        out.toByteArray()
    }

/**
 * Not on iOS: sending to a multicast group or a broadcast address needs Apple's multicast networking
 * entitlement, which is granted by request only. The client then knocks on the remembered addresses
 * and sweeps the /24 instead, which is plain HTTP.
 */
internal actual suspend fun udpProbe(
    payload: ByteArray,
    destinations: List<String>,
    port: Int,
    answer: (data: ByteArray, host: String) -> LocatedDesktop?,
): LocatedDesktop? = null

/** Wi-Fi and wired interfaces are `en*` on iOS; cellular (`pdp_ip*`), tunnels and AWDL are skipped. */
internal actual fun lanOwnAddresses(): List<String> =
    memScoped {
        val list = allocPointerTo<ifaddrs>()
        if (getifaddrs(list.ptr) != 0) return@memScoped emptyList()
        val found = mutableListOf<String>()
        try {
            var cursor: CPointer<ifaddrs>? = list.value
            while (cursor != null) {
                val entry = cursor.pointed
                val name = entry.ifa_name?.toKString().orEmpty()
                val flags = entry.ifa_flags.toInt()
                val address = entry.ifa_addr
                if (name.startsWith("en") && flags and IFF_UP != 0 && flags and IFF_LOOPBACK == 0 &&
                    address != null && address.pointed.sa_family.toInt() == AF_INET
                ) {
                    val raw = address.reinterpret<sockaddr_in>().pointed.sin_addr.s_addr
                    // s_addr is in network order: its first byte in memory is the first octet.
                    val octets = (0 until 4).map { (raw.toLong() ushr (8 * it)) and 0xff }
                    if (octets[0] != 169L || octets[1] != 254L) found += octets.joinToString(".")
                }
                cursor = entry.ifa_next
            }
        } finally {
            freeifaddrs(list.value)
        }
        found
    }

internal actual fun lanBroadcastAddresses(): List<String> = emptyList()

/** A byte array that grows by doubling; sync replies run to megabytes, too many to box one by one. */
private class GrowingBytes(
    initial: Int,
) {
    private var data = ByteArray(initial.coerceAtLeast(256))
    var size = 0
        private set

    fun append(
        source: ByteArray,
        count: Int,
    ) {
        if (size + count > data.size) {
            var capacity = data.size
            while (capacity < size + count) capacity *= 2
            data = data.copyOf(capacity)
        }
        source.copyInto(data, size, 0, count)
        size += count
    }

    fun toByteArray(): ByteArray = data.copyOf(size)
}
