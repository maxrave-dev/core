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

import com.maxrave.ktorext.lanHttpEngine
import io.ktor.client.HttpClient
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.request.header
import io.ktor.client.request.prepareRequest
import io.ktor.client.request.setBody
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsChannel
import io.ktor.http.contentLength
import io.ktor.utils.io.readRemaining
import kotlinx.io.readByteArray
import io.ktor.http.ContentType
import io.ktor.http.HttpMethod
import io.ktor.http.Url
import io.ktor.http.contentType
import io.ktor.http.isSuccess

/** This device's IPv4 addresses on Wi-Fi or Ethernet (no loopback, tunnels or link-local). */
internal expect fun ownLanAddresses(): List<String>

/** Bytes from the platform's secure generator, for the proxy's per-track paths. */
internal expect fun secureRandomBytes(size: Int): ByteArray

/** True on iOS: no multicast without an entitlement the app never takes, so SSDP asks each /24 host. */
internal expect val ssdpUnicastOnly: Boolean

/** RFC 1918 and link-local IPv4: the only hosts a receiver, its description or its control URLs may be on. */
internal fun isPrivateIpv4(host: String): Boolean {
    val parts = host.split('.').map { it.toIntOrNull() ?: return false }
    if (parts.size != 4 || parts.any { it !in 0..255 }) return false
    val (a, b) = parts
    return a == 10 || (a == 172 && b in 16..31) || (a == 192 && b == 168) || (a == 169 && b == 254)
}

/** The first three octets, so a receiver's address can be matched to the interface that reaches it. */
internal fun subnet24(ip: String): String = ip.substringBeforeLast('.')

/** Plain HTTP to receivers: no redirects (a description could otherwise send the app anywhere). */
internal val lanClient: HttpClient by lazy {
    HttpClient(lanHttpEngine()) {
        expectSuccess = false
        followRedirects = false
        install(HttpTimeout) {
            requestTimeoutMillis = 8_000
            connectTimeoutMillis = 4_000
            socketTimeoutMillis = 8_000
        }
    }
}

/** An http URL on [expectedHost], or null: every URL a receiver hands out must stay on that receiver. */
internal fun lanUrlOn(
    value: String,
    expectedHost: String,
): Url? {
    val url = runCatching { Url(value.trim()) }.getOrNull() ?: return null
    return url.takeIf { it.protocol.name == "http" && it.host == expectedHost && isPrivateIpv4(it.host) }
}

/** Resolves [path] (absolute or relative) against [base], then requires it to stay on the base's host. */
internal fun resolveOnHost(
    base: Url,
    path: String,
): Url? {
    val trimmed = path.trim()
    val absolute =
        when {
            trimmed.startsWith("http://") || trimmed.startsWith("https://") -> trimmed
            trimmed.startsWith("/") -> "http://${base.host}:${base.port}$trimmed"
            else -> "http://${base.host}:${base.port}${base.encodedPath.substringBeforeLast('/')}/$trimmed"
        }
    return lanUrlOn(absolute, base.host)
}

internal suspend fun lanGet(url: Url): ByteArray? =
    lanClient.prepareRequest(url) { method = HttpMethod.Get }.execute { response ->
        if (!response.status.isSuccess()) return@execute null
        response.boundedBody()
    }

/**
 * The body, or null past [MAX_XML_BYTES]: read in a bounded way, so a device on the network answering
 * with an endless body cannot fill memory during discovery.
 */
private suspend fun HttpResponse.boundedBody(): ByteArray? {
    if ((contentLength() ?: 0L) > MAX_XML_BYTES) return null
    val bytes = bodyAsChannel().readRemaining(MAX_XML_BYTES + 1L).readByteArray()
    return bytes.takeIf { it.size <= MAX_XML_BYTES }
}

/** One UPnP action; the response body, or an exception naming the UPnP fault. */
internal suspend fun soap(
    url: Url,
    serviceType: String,
    action: String,
    arguments: String,
): String {
    val envelope =
        """<?xml version="1.0" encoding="utf-8"?><s:Envelope xmlns:s="http://schemas.xmlsoap.org/soap/envelope/" """ +
            """s:encodingStyle="http://schemas.xmlsoap.org/soap/encoding/"><s:Body><u:$action xmlns:u="${xmlEscape(serviceType)}">""" +
            """$arguments</u:$action></s:Body></s:Envelope>"""
    val (status, body) =
        lanClient
            .prepareRequest(url) {
                method = HttpMethod.Post
                header("SOAPACTION", "\"$serviceType#$action\"")
                contentType(ContentType.Text.Xml.withParameter("charset", "utf-8"))
                setBody(envelope)
            }.execute { response -> response.status to (response.boundedBody() ?: ByteArray(0)).decodeToString() }
    if (!status.isSuccess()) {
        val code = xmlText(body, "errorCode")?.let { " (UPnP $it)" }.orEmpty()
        error("$action failed with HTTP ${status.value}$code")
    }
    return body
}

// A small, bounded reader is enough here: descriptions and SOAP answers are flat, and anything with a
// DOCTYPE is refused outright, so no entity can expand.
internal fun xmlText(
    xml: String,
    localName: String,
): String? = xmlTexts(xml, localName).firstOrNull()

internal fun xmlTexts(
    xml: String,
    localName: String,
): List<String> {
    if (xml.contains("<!DOCTYPE", ignoreCase = true)) return emptyList()
    val regex = Regex("<(?:[A-Za-z0-9_-]+:)?$localName(?:\\s[^>]*)?>(.*?)</(?:[A-Za-z0-9_-]+:)?$localName>", RegexOption.DOT_MATCHES_ALL)
    return regex.findAll(xml).map { xmlUnescape(it.groupValues[1].trim()) }.toList()
}

/** The opening tag's attributes of every [localName] element, with the element's inner XML. */
internal fun xmlElements(
    xml: String,
    localName: String,
): List<Pair<Map<String, String>, String>> {
    if (xml.contains("<!DOCTYPE", ignoreCase = true)) return emptyList()
    val regex =
        Regex("<(?:[A-Za-z0-9_-]+:)?$localName(\\s[^>]*?)?(?:/>|>(.*?)</(?:[A-Za-z0-9_-]+:)?$localName>)", RegexOption.DOT_MATCHES_ALL)
    val attribute = Regex("([A-Za-z_:][A-Za-z0-9_.:-]*)\\s*=\\s*\"([^\"]*)\"")
    return regex
        .findAll(xml)
        .map { match ->
            val attrs = attribute.findAll(match.groupValues[1]).associate { it.groupValues[1] to xmlUnescape(it.groupValues[2]) }
            attrs to match.groupValues[2]
        }.toList()
}

internal fun xmlEscape(value: String): String =
    buildString(value.length) {
        value.forEach { c ->
            when (c) {
                '&' -> append("&amp;")
                '<' -> append("&lt;")
                '>' -> append("&gt;")
                '"' -> append("&quot;")
                '\'' -> append("&apos;")
                else -> append(c)
            }
        }
    }

internal fun xmlUnescape(value: String): String =
    value
        .replace("&lt;", "<")
        .replace("&gt;", ">")
        .replace("&quot;", "\"")
        .replace("&apos;", "'")
        .replace("&amp;", "&")

/** "H:MM:SS" for UPnP Seek. */
internal fun formatUpnpTime(ms: Long): String {
    val total = (ms / 1000).coerceAtLeast(0)
    val h = total / 3600
    val m = (total % 3600) / 60
    val s = total % 60
    return "$h:${m.toString().padStart(2, '0')}:${s.toString().padStart(2, '0')}"
}

/** "H:MM:SS(.fff)" to ms; null for NOT_IMPLEMENTED and the like. */
internal fun parseUpnpTime(value: String?): Long? {
    val parts = value?.trim()?.split(':') ?: return null
    if (parts.size != 3) return null
    val h = parts[0].toLongOrNull() ?: return null
    val m = parts[1].toLongOrNull() ?: return null
    val s = parts[2].toDoubleOrNull() ?: return null
    return ((h * 3600 + m * 60) * 1000 + s * 1000).toLong()
}

internal const val MAX_XML_BYTES = 1_048_576
