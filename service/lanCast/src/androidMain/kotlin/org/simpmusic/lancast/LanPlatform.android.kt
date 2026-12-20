package org.simpmusic.lancast

import java.net.Inet4Address
import java.net.NetworkInterface
import java.security.SecureRandom

// Cellular, VPN and tunnel interfaces: a receiver is never there, and asking them would knock on strangers.
private val NOT_A_LAN = listOf("rmnet", "ccmni", "pdp", "v4-", "tun", "ppp", "dummy", "tailscale", "utun", "wg", "docker", "br-", "veth", "virbr", "vboxnet", "vmnet")

internal actual fun ownLanAddresses(): List<String> =
    runCatching { NetworkInterface.getNetworkInterfaces()?.toList().orEmpty() }
        .getOrDefault(emptyList())
        .filter { runCatching { it.isUp && !it.isLoopback && !it.isVirtual }.getOrDefault(false) }
        .filterNot { nic -> NOT_A_LAN.any { nic.name.startsWith(it) } }
        .flatMap { nic -> nic.inetAddresses.toList() }
        .filterIsInstance<Inet4Address>()
        .filterNot { it.isLinkLocalAddress }
        .mapNotNull { it.hostAddress }
        .filter(::isPrivateIpv4)

internal actual val ssdpUnicastOnly: Boolean = false

internal actual fun secureRandomBytes(size: Int): ByteArray = ByteArray(size).also { SecureRandom().nextBytes(it) }
