package com.maxrave.kotlinytmusicscraper.utils

import java.security.MessageDigest
import java.time.Instant

actual fun ByteArray.toHex(): String = joinToString(separator = "") { eachByte -> "%02x".format(eachByte) }

actual fun sha1(str: String): String = MessageDigest.getInstance("SHA-1").digest(str.toByteArray()).toHex()

internal actual fun currentEpochSecond(): Long = Instant.now().epochSecond
