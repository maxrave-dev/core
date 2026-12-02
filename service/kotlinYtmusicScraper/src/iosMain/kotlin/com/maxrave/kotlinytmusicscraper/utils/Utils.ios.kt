package com.maxrave.kotlinytmusicscraper.utils

import okio.ByteString.Companion.encodeUtf8
import kotlin.time.Clock

actual fun ByteArray.toHex(): String = joinToString(separator = "") { (it.toInt() and 0xff).toString(16).padStart(2, '0') }

actual fun sha1(str: String): String = str.encodeUtf8().sha1().hex()

internal actual fun currentEpochSecond(): Long = Clock.System.now().epochSeconds
