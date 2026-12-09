package com.maxrave.data.parser

// "%02d:%02d".format on Android and Desktop, as the parsers always wrote it (TrackDuration.android.kt /
// TrackDuration.jvm.kt); iOS has no String.format, so it gets its own actual.
internal expect fun formatTrackDuration(seconds: Int): String
