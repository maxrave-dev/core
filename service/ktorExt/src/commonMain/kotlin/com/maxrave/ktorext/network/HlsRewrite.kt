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

package com.maxrave.ktorext.network

/**
 * For the stream relays (Desktop mpv, iOS AVPlayer). An HLS playlist names its media by URL, and a
 * player fetches each of those URLs itself; relaying the playlist alone would leave every segment going
 * direct. So a relayed playlist has each URL in it replaced by the relay's link for that URL.
 */

/** Whether a response is an HLS playlist, by its type or by YouTube's manifest path. */
fun isHlsPlaylist(
    url: String,
    contentType: String?,
): Boolean {
    val type = contentType?.lowercase().orEmpty()
    if ("mpegurl" in type) return true
    val path = url.substringBefore('?').substringBefore('#')
    return path.endsWith(".m3u8") || "/api/manifest/hls_" in path
}

/**
 * [body] with every URL it names, absolute or relative to [playlistUrl], passed through [link]: media
 * and variant lines, and the `URI="…"` attribute of tags such as EXT-X-KEY, EXT-X-MAP and EXT-X-MEDIA.
 * Only http(s) URLs are handed to [link]; anything else (a FairPlay `skd://` key, `data:`) stays as it is.
 */
fun rewriteHlsPlaylist(
    body: String,
    playlistUrl: String,
    link: (String) -> String,
): String {
    fun relayed(reference: String): String {
        val absolute = resolveUrl(playlistUrl, reference)
        return if (absolute.startsWith("https://") || absolute.startsWith("http://")) link(absolute) else reference
    }
    return body.lineSequence().joinToString("\n") { raw ->
        val line = raw.trimEnd('\r')
        when {
            line.isBlank() -> line
            line.startsWith("#") -> URI_ATTRIBUTE.replace(line) { match -> "URI=\"" + relayed(match.groupValues[1]) + "\"" }
            else -> relayed(line.trim())
        }
    }
}

private val URI_ATTRIBUTE = Regex("""URI="([^"]*)"""")

/** [reference] resolved against [base] (RFC 3986, without dot segments, which playlists do not use). */
internal fun resolveUrl(
    base: String,
    reference: String,
): String {
    if (Regex("^[A-Za-z][A-Za-z0-9+.-]*:").containsMatchIn(reference)) return reference
    val scheme = base.substringBefore("://", missingDelimiterValue = "")
    if (scheme.isEmpty()) return reference
    val rest = base.substringAfter("://")
    val authority = rest.takeWhile { it != '/' && it != '?' && it != '#' }
    val path = rest.removePrefix(authority).substringBefore('?').substringBefore('#')
    return when {
        reference.startsWith("//") -> "$scheme:$reference"
        reference.startsWith("/") -> "$scheme://$authority$reference"
        reference.startsWith("?") -> "$scheme://$authority$path$reference"
        else -> "$scheme://$authority${path.substringBeforeLast('/', missingDelimiterValue = "")}/$reference"
    }
}
