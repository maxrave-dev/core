package com.maxrave.kotlinytmusicscraper

// PipePipe and BravePipe run here as they are; the native port is for iOS only.
internal actual val playsNatively: Boolean = false

internal actual suspend fun webRemixFormats(
    ytMusic: Ytmusic,
    videoId: String,
    cipher: NativeCipher,
): WebRemixFormats? = WebRemixFormats(emptyList(), null)

internal actual suspend fun invalidateLocalCipher() = Unit
