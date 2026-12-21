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

import com.maxrave.domain.mediaservice.player.RemoteKind
import com.maxrave.logger.Logger
import io.ktor.http.Url
import io.ktor.network.selector.SelectorManager
import io.ktor.network.sockets.BoundDatagramSocket
import io.ktor.network.sockets.Datagram
import io.ktor.network.sockets.InetSocketAddress
import io.ktor.network.sockets.aSocket
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.io.Buffer
import kotlinx.io.readByteArray

/** A receiver found on the home network, with everything needed to drive it. */
data class LanReceiver(
    val id: String,
    val name: String,
    val kind: RemoteKind,
    val host: String,
    val port: Int,
    internal val avTransportUrl: Url? = null,
    internal val avTransportType: String? = null,
    internal val renderingUrl: Url? = null,
    internal val renderingType: String? = null,
    /** Hosts allowed to fetch from the cast proxy: the receiver, or every speaker of a Sonos group. */
    val peers: Set<String> = setOf(host),
)

/** A `_fcast._tcp` service: its instance name and where it listens. */
internal data class MdnsService(
    val name: String,
    val host: String,
    val port: Int,
)

/** FCast receivers announce `_fcast._tcp` over mDNS (Bonjour on iOS). */
internal expect suspend fun browseFcast(windowMs: Long): List<MdnsService>

object LanDiscovery {
    private const val TAG = "LanCast"

    /** One pass: SSDP for DLNA and Sonos, mDNS for FCast, ~3 s. */
    suspend fun scan(): List<LanReceiver> =
        coroutineScope {
            val upnp = async { runCatching { upnpReceivers() }.onFailure(::logFailure).getOrDefault(emptyList()) }
            val fcast =
                async {
                    runCatching {
                        browseFcast(SEARCH_WINDOW_MS)
                            .filter { isPrivateIpv4(it.host) }
                            .map { LanReceiver("fcast:${it.host}:${it.port}", it.name, RemoteKind.FCAST, it.host, it.port) }
                    }.onFailure(::logFailure).getOrDefault(emptyList())
                }
            (upnp.await() + fcast.await()).distinctBy { it.id }
        }

    private fun logFailure(error: Throwable) {
        if (error is CancellationException) throw error
        Logger.w(TAG, "discovery failed: ${error.message}")
    }

    private suspend fun upnpReceivers(): List<LanReceiver> =
        coroutineScope {
            val hits = ssdpSearch()
            val described =
                hits
                    .distinctBy { it.location }
                    .map { hit -> async { runCatching { describe(hit) }.getOrNull() } }
                    .awaitAll()
                    .filterNotNull()
            val (sonos, dlna) = described.partition { it.kind == RemoteKind.SONOS }
            dlna.distinctBy { it.id } + sonosGroups(sonos)
        }

    /** Reads the UPnP description; every URL in it must stay on the host that answered the search. */
    private suspend fun describe(hit: SsdpHit): LanReceiver? {
        val location = lanUrlOn(hit.location, hit.from) ?: return null
        val xml = lanGet(location)?.decodeToString() ?: return null
        val device = xmlElements(xml, "device").firstOrNull()?.second ?: return null
        val isSonos = xmlText(device, "manufacturer")?.contains("Sonos", ignoreCase = true) == true
        // Sonos's friendlyName is "<ip> - <model> - RINCON_…"; roomName is what people recognise.
        val name =
            (if (isSonos) xmlText(device, "roomName") else null)?.takeIf { it.isNotBlank() }
                ?: xmlText(device, "friendlyName")?.takeIf { it.isNotBlank() }
                ?: return null
        val udn = xmlText(device, "UDN")?.trim()?.takeIf { it.isNotEmpty() } ?: location.toString()
        val services = xmlElements(xml, "service").map { it.second }
        val av = services.firstOrNull { xmlText(it, "serviceType")?.contains(":AVTransport:") == true } ?: return null
        val rc = services.firstOrNull { xmlText(it, "serviceType")?.contains(":RenderingControl:") == true }
        val avUrl = xmlText(av, "controlURL")?.let { resolveOnHost(location, it) } ?: return null
        return LanReceiver(
            id = "upnp:$udn",
            name = name,
            kind = if (isSonos) RemoteKind.SONOS else RemoteKind.DLNA,
            host = location.host,
            port = location.port,
            avTransportUrl = avUrl,
            avTransportType = xmlText(av, "serviceType"),
            renderingUrl = rc?.let { xmlText(it, "controlURL") }?.let { resolveOnHost(location, it) },
            renderingType = rc?.let { xmlText(it, "serviceType") },
        )
    }

    /**
     * Each Sonos group once, at its coordinator: grouped, bonded and satellite speakers all answer the
     * search, but only the coordinator takes transport commands (the others fail with UPnP 800). The
     * group's speakers are the proxy's allowed peers. Without the topology, every speaker is listed.
     */
    private suspend fun sonosGroups(speakers: List<LanReceiver>): List<LanReceiver> {
        if (speakers.isEmpty()) return speakers
        val state =
            speakers.firstNotNullOfOrNull { speaker ->
                runCatching {
                    val control = lanUrlOn("http://${speaker.host}:${speaker.port}/ZoneGroupTopology/Control", speaker.host) ?: return@runCatching null
                    xmlText(soap(control, SONOS_TOPOLOGY, "GetZoneGroupState", ""), "ZoneGroupState")
                }.getOrNull()
            } ?: return speakers.distinctBy { it.id }
        val byUdn = speakers.associateBy { it.id.removePrefix("upnp:uuid:") }
        return xmlElements(state, "ZoneGroup").mapNotNull { (attrs, inner) ->
            val coordinator = attrs["Coordinator"] ?: return@mapNotNull null
            val members = xmlElements(inner, "ZoneGroupMember").map { it.first }.filter { it["Invisible"] != "1" }
            val leader = byUdn[coordinator] ?: return@mapNotNull null
            val names = members.mapNotNull { it["ZoneName"]?.trim()?.takeIf(String::isNotEmpty) }.distinct()
            // Only speakers whose address was verified by their own answer go on the allow list.
            val peers =
                members
                    .mapNotNull { it["UUID"]?.let(byUdn::get)?.host }
                    .toSet() + leader.host
            leader.copy(name = names.joinToString(" + ").ifEmpty { leader.name }, peers = peers)
        }
    }

    private const val SONOS_TOPOLOGY = "urn:schemas-upnp-org:service:ZoneGroupTopology:1"
}

internal data class SsdpHit(
    val from: String,
    val location: String,
)

private val SEARCH_TARGETS = listOf("urn:schemas-upnp-org:device:MediaRenderer:1", "urn:schemas-upnp-org:device:ZonePlayer:1")
internal const val SEARCH_WINDOW_MS = 3_000L

/**
 * M-SEARCH for media renderers and Sonos players. Android and Desktop ask the multicast group; iOS
 * asks every host of each /24 it is on, one by one, at UPnP 1.1's default unicast search port 1900.
 * Only answers whose LOCATION is on the answering host are kept.
 */
internal suspend fun ssdpSearch(): List<SsdpHit> {
    val selector = SelectorManager(Dispatchers.Default)
    val socket = aSocket(selector).udp().bind(InetSocketAddress("0.0.0.0", 0))
    try {
        val own = ownLanAddresses()
        val targets =
            if (ssdpUnicastOnly) {
                own.flatMap { ip -> (1..254).map { "${subnet24(ip)}.$it" } }.filterNot { it in own }.distinct()
            } else {
                listOf("239.255.255.250")
            }
        for (st in SEARCH_TARGETS) {
            for (target in targets) {
                val message =
                    "M-SEARCH * HTTP/1.1\r\nHOST: $target:1900\r\nMAN: \"ssdp:discover\"\r\n" +
                        (if (ssdpUnicastOnly) "" else "MX: 2\r\n") +
                        "ST: $st\r\nUSER-AGENT: SimpMusic UPnP/1.1\r\n\r\n"
                runCatching { socket.send(Datagram(Buffer().apply { write(message.encodeToByteArray()) }, InetSocketAddress(target, 1900))) }
            }
        }
        return receiveAll(socket, SEARCH_WINDOW_MS) { text, from ->
            val headers =
                text
                    .split("\r\n", "\n")
                    .mapNotNull { line -> line.indexOf(':').takeIf { it > 0 }?.let { line.substring(0, it).trim().lowercase() to line.substring(it + 1).trim() } }
                    .toMap()
            val location = headers["location"] ?: return@receiveAll null
            if (!isPrivateIpv4(from) || lanUrlOn(location, from) == null) return@receiveAll null
            SsdpHit(from, location)
        }
    } finally {
        socket.close()
        selector.close()
    }
}

internal suspend fun <T> receiveAll(
    socket: BoundDatagramSocket,
    windowMs: Long,
    parse: (String, String) -> T?,
): List<T> {
    val found = mutableListOf<T>()
    withTimeoutOrNull(windowMs) {
        while (true) {
            val datagram = socket.receive()
            val from = (datagram.address as? InetSocketAddress)?.hostname ?: continue
            parse(datagram.packet.readByteArray().decodeToString(), from)?.let(found::add)
        }
    }
    return found
}
