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
