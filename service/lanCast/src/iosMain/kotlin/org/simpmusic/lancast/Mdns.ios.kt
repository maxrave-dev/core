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

@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package org.simpmusic.lancast

import kotlinx.cinterop.ByteVar
import kotlinx.cinterop.get
import kotlinx.cinterop.reinterpret
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import platform.Foundation.NSData
import platform.Foundation.NSNetService
import platform.Foundation.NSNetServiceBrowser
import platform.Foundation.NSNetServiceBrowserDelegateProtocol
import platform.Foundation.NSNetServiceDelegateProtocol
import platform.darwin.NSObject

/**
 * Bonjour browse for `_fcast._tcp` (declared in Info.plist's NSBonjourServices). Runs on the main run
 * loop, where NSNetServiceBrowser delivers its callbacks; each found service is resolved for its IPv4
 * address and port.
 */
internal actual suspend fun browseFcast(windowMs: Long): List<MdnsService> =
    withContext(Dispatchers.Main) {
        val collector = BonjourCollector()
        val browser = NSNetServiceBrowser()
        browser.delegate = collector
        browser.searchForServicesOfType("_fcast._tcp.", inDomain = "local.")
        try {
            delay(windowMs)
        } finally {
            browser.stop()
            collector.pending.forEach { it.stop() }
        }
        collector.found.toList()
    }

private class BonjourCollector :
    NSObject(),
    NSNetServiceBrowserDelegateProtocol,
    NSNetServiceDelegateProtocol {
    val pending = mutableListOf<NSNetService>()
    val found = mutableListOf<MdnsService>()

    override fun netServiceBrowser(
        browser: NSNetServiceBrowser,
        didFindService: NSNetService,
        moreComing: Boolean,
    ) {
        pending += didFindService
        didFindService.delegate = this
        didFindService.resolveWithTimeout(2.0)
    }

    override fun netServiceDidResolveAddress(sender: NSNetService) {
        val ip = sender.addresses?.firstNotNullOfOrNull { (it as? NSData)?.ipv4() } ?: return
        found.removeAll { it.name == sender.name }
        found += MdnsService(sender.name, ip, sender.port.toInt())
    }
}

/** The IPv4 address in a `sockaddr_in` (len, family, port, address), or null for IPv6. */
private fun NSData.ipv4(): String? {
    if (length.toInt() < 8) return null
    val bytes = this.bytes?.reinterpret<ByteVar>() ?: return null
    if (bytes[1].toInt() != 2) return null // AF_INET
    return (4 until 8).joinToString(".") { (bytes[it].toInt() and 0xff).toString() }
}
