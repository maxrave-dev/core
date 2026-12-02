package com.maxrave.data.parser

internal actual fun formatTrackDuration(seconds: Int): String = "%02d:%02d".format(seconds / 60, seconds % 60)
