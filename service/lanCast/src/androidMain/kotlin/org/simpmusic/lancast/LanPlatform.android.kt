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
