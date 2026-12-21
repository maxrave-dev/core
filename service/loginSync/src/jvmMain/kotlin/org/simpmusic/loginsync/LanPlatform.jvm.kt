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

package org.simpmusic.loginsync

import com.maxrave.logger.Logger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.Inet4Address
import java.net.InetAddress
import java.net.NetworkInterface
import java.net.SocketTimeoutException
import java.security.GeneralSecurityException
import java.security.SecureRandom
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

private val random = SecureRandom()

internal actual fun secureRandomBytes(size: Int): ByteArray = ByteArray(size).also(random::nextBytes)

internal actual object LoginSyncCipher {
    actual fun newKey(): ByteArray = ByteArray(LoginSyncWire.KEY_BYTES).also(random::nextBytes)

    actual fun seal(
        key: ByteArray,
        aad: ByteArray,
        plain: ByteArray,
    ): ByteArray {
        val nonce = ByteArray(LoginSyncWire.NONCE_BYTES).also(random::nextBytes)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(LoginSyncWire.TAG_BITS, nonce))
        cipher.updateAAD(aad)
        return nonce + cipher.doFinal(plain)
    }

    actual fun open(
        key: ByteArray,
        aad: ByteArray,
        sealed: ByteArray,
    ): ByteArray? {
        if (sealed.size < LoginSyncWire.NONCE_BYTES + LoginSyncWire.TAG_BITS / 8) return null
        return try {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            val spec = GCMParameterSpec(LoginSyncWire.TAG_BITS, sealed, 0, LoginSyncWire.NONCE_BYTES)
            cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), spec)
            cipher.updateAAD(aad)
            cipher.doFinal(sealed, LoginSyncWire.NONCE_BYTES, sealed.size - LoginSyncWire.NONCE_BYTES)
        } catch (e: GeneralSecurityException) {
            null
        }
    }
}

internal actual fun gzipBytes(plain: ByteArray): ByteArray =
    ByteArrayOutputStream().use { out ->
        GZIPOutputStream(out).use { it.write(plain) }
        out.toByteArray()
    }

internal actual fun gunzipBytes(
    packed: ByteArray,
    maxPlainBytes: Int,
): ByteArray? =
    GZIPInputStream(ByteArrayInputStream(packed)).use { input ->
        val out = ByteArrayOutputStream()
        val buffer = ByteArray(64 * 1024)
        while (true) {
            val read = input.read(buffer)
            if (read < 0) break
            out.write(buffer, 0, read)
            if (out.size() > maxPlainBytes) return null
        }
        out.toByteArray()
    }

internal actual suspend fun udpProbe(
    payload: ByteArray,
    destinations: List<String>,
    port: Int,
    answer: (data: ByteArray, host: String) -> LocatedDesktop?,
): LocatedDesktop? =
    withContext(Dispatchers.IO) {
        try {
            DatagramSocket().use { socket ->
                socket.broadcast = true
                socket.soTimeout = 300
                destinations.forEach { address ->
                    runCatching { socket.send(DatagramPacket(payload, payload.size, InetAddress.getByName(address), port)) }
                }
                val deadline = System.currentTimeMillis() + 1_500
                val buffer = ByteArray(8192)
                while (System.currentTimeMillis() < deadline) {
                    val packet = DatagramPacket(buffer, buffer.size)
                    try {
                        socket.receive(packet)
                    } catch (e: SocketTimeoutException) {
                        continue
                    }
                    val data = packet.data.copyOfRange(packet.offset, packet.offset + packet.length)
                    val host = packet.address?.hostAddress ?: continue
                    answer(data, host)?.let { return@use it }
                }
                null
            }
        } catch (e: Exception) {
            if (e is CancellationException) throw e
            Logger.e("PairedSyncClient", "probe failed", e)
            null
        }
    }

// Cellular, VPN and tunnel interfaces on Android and desktops: sweeping them would knock on strangers.
private val NOT_A_LAN = listOf("rmnet", "ccmni", "pdp", "v4-", "tun", "ppp", "dummy", "tailscale", "utun", "wg")

private fun interfaces(): List<NetworkInterface> =
    runCatching { NetworkInterface.getNetworkInterfaces()?.toList().orEmpty() }
        .getOrDefault(emptyList())
        .filter { runCatching { it.isUp && !it.isLoopback && !it.isVirtual }.getOrDefault(false) }

internal actual fun lanOwnAddresses(): List<String> =
    interfaces()
        .filterNot { nic -> NOT_A_LAN.any { nic.name.startsWith(it) } }
        .flatMap { nic -> nic.inetAddresses.toList() }
        .filterIsInstance<Inet4Address>()
        .filterNot { it.isLinkLocalAddress }
        .mapNotNull { it.hostAddress }

internal actual fun lanBroadcastAddresses(): List<String> =
    interfaces()
        .flatMap { nic -> nic.interfaceAddresses.orEmpty() }
        .mapNotNull { it.broadcast?.hostAddress }
