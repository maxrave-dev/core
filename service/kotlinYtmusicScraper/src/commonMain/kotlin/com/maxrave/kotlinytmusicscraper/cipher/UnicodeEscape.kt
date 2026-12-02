package com.maxrave.kotlinytmusicscraper.cipher

// "\\u%04x".format on Android and Desktop (UnicodeEscape.android.kt / UnicodeEscape.jvm.kt); iOS has no String.format.
internal expect fun unicodeEscape(code: Int): String
