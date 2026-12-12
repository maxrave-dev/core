package com.maxrave.domain.data.model.lyrics

import com.maxrave.domain.data.model.metadata.Lyrics

/** A copy of a song's lyrics the user can pick, with the song as its source names it. */
data class LyricsCandidate(
    val source: LyricsSource,
    val title: String,
    val artist: String,
    val durationSeconds: Int?,
    val lyrics: Lyrics,
)

/** What one source had for a search. [failed] tells a source that could not be asked from one with nothing. */
data class LyricsSourceAnswer(
    val source: LyricsSource,
    val candidates: List<LyricsCandidate>,
    val failed: Boolean = false,
)
