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
