package com.maxrave.domain.data.model.recognition

/** One song the microphone recognized. [recognizedAt] is epoch milliseconds. */
data class RecognizedSong(
    val title: String,
    val artist: String,
    val coverArt: String? = null,
    val recognizedAt: Long,
)
