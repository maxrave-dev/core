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

package org.simpmusic.lancast

import io.ktor.network.selector.SelectorManager
import io.ktor.network.sockets.Datagram
import io.ktor.network.sockets.InetSocketAddress
import io.ktor.network.sockets.aSocket
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.io.Buffer
import kotlinx.io.readByteArray

/**
 * A one-shot mDNS query in the "legacy unicast" form (RFC 6762 §6.7): sent from an ordinary port, so
 * responders answer straight back to it and the app never joins the multicast group. Used on Android
 * and the Desktop; iOS browses with Bonjour instead (raw multicast needs an entitlement there).
 */
internal suspend fun mdnsQuery(
    service: String,
    windowMs: Long,
): List<MdnsService> {
    val selector = SelectorManager(Dispatchers.Default)
    val socket = aSocket(selector).udp().bind(InetSocketAddress("0.0.0.0", 0))
    try {
        socket.send(Datagram(Buffer().apply { write(ptrQuery(service)) }, InetSocketAddress("224.0.0.251", 5353)))
        val ptr = mutableSetOf<String>()
        val srv = mutableMapOf<String, Pair<String, Int>>()
        val a = mutableMapOf<String, String>()
        withTimeoutOrNull(windowMs) {
            while (true) {
                val datagram = socket.receive()
                runCatching { readRecords(datagram.packet.readByteArray(), service, ptr, srv, a) }
            }
        }
        return ptr.mapNotNull { instance ->
            val (target, port) = srv[instance] ?: return@mapNotNull null
            val ip = a[target] ?: return@mapNotNull null
            MdnsService(instance.removeSuffix(".$service"), ip, port)
        }
    } finally {
        socket.close()
        selector.close()
    }
}

private fun ptrQuery(service: String): ByteArray {
    val out = mutableListOf<Byte>()

    fun u16(v: Int) {
        out += (v shr 8).toByte()
        out += v.toByte()
    }
    u16(0x5153) // id, echoed back by legacy unicast answers
    u16(0) // flags: standard query
    u16(1) // one question
    u16(0)
    u16(0)
    u16(0)
    service.split('.').filter { it.isNotEmpty() }.forEach { label ->
        val bytes = label.encodeToByteArray()
        out += bytes.size.toByte()
        out += bytes.toList()
    }
    out += 0
    u16(12) // PTR
    u16(0x8001) // IN, unicast response requested
    return out.toByteArray()
}

private fun readRecords(
    data: ByteArray,
    service: String,
    ptr: MutableSet<String>,
    srv: MutableMap<String, Pair<String, Int>>,
    a: MutableMap<String, String>,
) {
    fun u16(at: Int) = ((data[at].toInt() and 0xff) shl 8) or (data[at + 1].toInt() and 0xff)

    // Returns the dotted name at [start] (following compression pointers) and where the name ended.
    fun name(start: Int): Pair<String, Int> {
        val labels = mutableListOf<String>()
        var pos = start
        var end = -1
        var hops = 0
        while (true) {
            val len = data[pos].toInt() and 0xff
            when {
                len == 0 -> {
                    if (end < 0) end = pos + 1
                    break
                }
                len and 0xc0 == 0xc0 -> {
                    if (end < 0) end = pos + 2
                    pos = ((len and 0x3f) shl 8) or (data[pos + 1].toInt() and 0xff)
                    require(++hops < 32)
                }
                else -> {
                    labels += data.copyOfRange(pos + 1, pos + 1 + len).decodeToString()
                    pos += 1 + len
                }
            }
        }
        return labels.joinToString(".") to end
    }

    val questions = u16(4)
    val records = u16(6) + u16(8) + u16(10)
    var pos = 12
    repeat(questions) { pos = name(pos).second + 4 }
    repeat(records) {
        val (owner, afterName) = name(pos)
        val type = u16(afterName)
        val length = u16(afterName + 8)
        val rdata = afterName + 10
        when (type) {
            12 -> if (owner.equals(service, ignoreCase = true)) ptr += name(rdata).first
            33 -> srv[owner] = name(rdata + 6).first to u16(rdata + 4)
            1 ->
                if (length == 4) {
                    a[owner] = (0 until 4).joinToString(".") { (data[rdata + it].toInt() and 0xff).toString() }
                }
        }
        pos = rdata + length
    }
}
