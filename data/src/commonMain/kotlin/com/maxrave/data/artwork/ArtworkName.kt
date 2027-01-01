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

package com.maxrave.data.artwork

import okio.ByteString.Companion.encodeUtf8

/** What the address of a picked cover starts with; the name of its file follows. The same text on every device. */
internal const val PICKED_SCHEME = "simpmusic-artwork:"

/** The side covers of downloads are stored at: the most the Desktop app reads again while it draws (artwork.rs QUICK). */
private const val STORED_SIDE = 960

private val PICKED_NAME = Regex("cover_[0-9]{1,10}\\.jpg")
private val GOOGLE_HOSTS = listOf("googleusercontent.com", "ggpht.com")

/** `=w544-h544-l90-rj` and `=s1200`: how large a picture is asked for, not which one it is. */
private val GOOGLE_SIZE = Regex("=(?:w[0-9]+-h[0-9]+|s[0-9]+)([^=/]*)$")

internal fun isPickedName(name: String): Boolean = PICKED_NAME.matches(name)

/**
 * Named after what is in it, not after the moment: a new picture gets a new name, so nothing that caches
 * by address shows the one before, and the same picture keeps its own.
 */
internal fun pickedCoverName(jpeg: ByteArray): String = "cover_${jpeg.contentHashCode().toUInt()}.jpg"

/**
 * The name of a picked cover in the store, or null when [address] is not one. Rows written before the
 * store existed hold the path of a file instead, on this device or, after a library sync, on another:
 * the last part of it is the same name.
 */
internal fun pickedName(address: String): String? =
    when {
        address.startsWith(PICKED_SCHEME) -> address.removePrefix(PICKED_SCHEME)
        address.startsWith("file:") -> address.substringAfterLast('/')
        else -> null
    }?.takeIf(::isPickedName)

/**
 * The name [address] has in the store, whether the store holds it or not; null for an address it never
 * holds. Two addresses of one picture get one name: Google's differ in the size they ask for, YouTube's
 * video thumbnails in the file and in a signature that is another one on every page.
 *
 * `desktopRust/src/artwork/store.rs` has the same rule, and both are held to the same values by their tests.
 */
internal fun artworkName(address: String): String? {
    pickedName(address)?.let { return it }
    val picture = withoutScheme(address) ?: return null
    val video = videoOf(picture)
    val key =
        when {
            video != null -> "ytimg/$video"
            isGoogle(picture) -> GOOGLE_SIZE.replace(picture, "")
            else -> picture
        }
    return key.encodeUtf8().sha256().hex()
}

/** Where the picture at [address] is fetched from for the store: the first of these that has it. */
internal fun fetchAddresses(address: String): List<String> {
    val picture = withoutScheme(address) ?: return emptyList()
    val video = videoOf(picture)
    return when {
        // Only videos in HD have the first; the last is there for every video.
        video != null ->
            listOf(
                "https://i.ytimg.com/vi/$video/maxresdefault.jpg",
                "https://$picture",
                "https://i.ytimg.com/vi/$video/hqdefault.jpg",
            ).distinct()

        isGoogle(picture) ->
            listOf(
                GOOGLE_SIZE.replace(address) { size ->
                    val asked = if (size.value.startsWith("=s")) "=s$STORED_SIDE" else "=w$STORED_SIDE-h$STORED_SIDE"
                    asked + size.groupValues[1]
                },
            )

        else -> listOf(address)
    }
}

private fun withoutScheme(address: String): String? =
    when {
        address.startsWith("https://") -> address.removePrefix("https://")
        address.startsWith("http://") -> address.removePrefix("http://")
        else -> null
    }?.takeIf { it.isNotEmpty() }

private fun isGoogle(picture: String): Boolean = GOOGLE_HOSTS.any { picture.isFrom(it) }

/** `i.ytimg.com/vi/<id>/hq720.jpg?sqp=...`: the id of the video, null for every other picture. */
private fun videoOf(picture: String): String? {
    if (!picture.isFrom("ytimg.com")) return null
    val path = picture.substringAfter('/', "")
    val file =
        when {
            path.startsWith("vi/") -> path.removePrefix("vi/")
            path.startsWith("vi_webp/") -> path.removePrefix("vi_webp/")
            else -> return null
        }
    return file.substringBefore('/', "").ifEmpty { null }
}

private fun String.isFrom(domain: String): Boolean {
    val host = substringBefore('/')
    return host == domain || host.endsWith(".$domain")
}

/** The pictures the app's image loaders read on every platform. Anything else a server answers with is not kept. */
internal fun isPicture(bytes: ByteArray): Boolean = isJpeg(bytes) || bytes.startsWith(0, 0x89, 0x50, 0x4E, 0x47) || isWebp(bytes)

internal fun isJpeg(bytes: ByteArray): Boolean = bytes.startsWith(0, 0xFF, 0xD8, 0xFF)

private fun isWebp(bytes: ByteArray): Boolean =
    bytes.startsWith(0, 0x52, 0x49, 0x46, 0x46) && bytes.startsWith(8, 0x57, 0x45, 0x42, 0x50)

private fun ByteArray.startsWith(
    from: Int,
    vararg signature: Int,
): Boolean = size >= from + signature.size && signature.indices.all { this[from + it] == signature[it].toByte() }
