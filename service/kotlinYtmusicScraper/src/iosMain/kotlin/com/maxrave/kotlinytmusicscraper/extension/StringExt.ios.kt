package com.maxrave.kotlinytmusicscraper.extension

import okio.ByteString.Companion.encodeUtf8

actual fun String.sha256(): String = encodeUtf8().sha256().hex()
