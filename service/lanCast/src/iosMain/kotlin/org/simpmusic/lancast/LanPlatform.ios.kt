@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package org.simpmusic.lancast

import kotlinx.cinterop.CPointer
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.convert
import kotlinx.cinterop.usePinned
import platform.Security.SecRandomCopyBytes
import platform.Security.kSecRandomDefault
import kotlinx.cinterop.allocPointerTo
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.pointed
import kotlinx.cinterop.ptr
import kotlinx.cinterop.reinterpret
import kotlinx.cinterop.toKString
import kotlinx.cinterop.value
import platform.darwin.freeifaddrs
import platform.darwin.getifaddrs
import platform.darwin.ifaddrs
import platform.posix.AF_INET
import platform.posix.IFF_LOOPBACK
import platform.posix.IFF_UP
import platform.posix.sockaddr_in

/** Wi-Fi and wired interfaces are `en*` on iOS; cellular (`pdp_ip*`), tunnels and AWDL are skipped. */
internal actual fun ownLanAddresses(): List<String> =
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
                    val ip = (0 until 4).joinToString(".") { ((raw.toLong() ushr (8 * it)) and 0xff).toString() }
                    if (isPrivateIpv4(ip) && !ip.startsWith("169.254.")) found += ip
                }
                cursor = entry.ifa_next
            }
        } finally {
            freeifaddrs(list.value)
        }
        found
    }

internal actual val ssdpUnicastOnly: Boolean = true

internal actual fun secureRandomBytes(size: Int): ByteArray {
    val bytes = ByteArray(size)
    val status = bytes.usePinned { SecRandomCopyBytes(kSecRandomDefault, size.convert(), it.addressOf(0)) }
    check(status == 0) { "SecRandomCopyBytes failed: $status" }
    return bytes
}
