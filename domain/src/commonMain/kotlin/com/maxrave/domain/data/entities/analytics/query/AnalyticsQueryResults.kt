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

package com.maxrave.domain.data.entities.analytics.query

import androidx.room.ColumnInfo
import com.maxrave.domain.data.model.genre.SongGenre
import kotlinx.datetime.LocalDateTime

/**
 * One play, reduced to the two columns every derived statistic needs.
 *
 * [timestamp] is a `LocalDateTime` so that Room's converter decodes it, and nothing here has to
 * know how the column is encoded. That is not a detail worth re-deriving: `Converters` writes every
 * LocalDateTime with `toInstant(TimeZone.UTC)`, so the column holds the local WALL CLOCK dressed up
 * as UTC — reading it as a raw `Long` and decoding it with the machine's own zone applies the
 * offset a second time, which is a silent seven-hour error in Vietnam and a silent zero-hour one in
 * London. Asking for the type the converter understands removes the choice, and the mistake with it.
 */
data class PlaybackSample(
    @ColumnInfo(name = "timestamp") val timestamp: LocalDateTime,
    @ColumnInfo(name = "listenedSecond") val listenedSecond: Long,
)

/**
 * One play as Smart downloads score it: which song, when, and how much of it was heard.
 * [timestamp] is a `LocalDateTime` for the same reason as in [PlaybackSample].
 */
data class SongPlaySample(
    @ColumnInfo(name = "videoId") val videoId: String,
    @ColumnInfo(name = "timestamp") val timestamp: LocalDateTime,
    @ColumnInfo(name = "durationSecond") val durationSecond: Long,
    @ColumnInfo(name = "listenedSecond") val listenedSecond: Long,
)

/** When an artist was first played inside a span. [timestamp] is a `LocalDateTime` as in [PlaybackSample]. */
data class ArtistFirstPlay(
    @ColumnInfo(name = "channelId") val channelId: String,
    @ColumnInfo(name = "timestamp") val timestamp: LocalDateTime,
)

/**
 * Plays whose album carries a release year, bucketed by decade.
 *
 * Only plays that have an `albumBrowseId` AND an album row with a parseable year can be counted —
 * radio and stray videos have neither — so this is always a partial view. The count of plays that
 * could be dated is reported alongside it, because a distribution that silently omits an unknown
 * share of its input is not a distribution.
 */
data class DecadeCount(
    @ColumnInfo(name = "decade") val decade: Int,
    @ColumnInfo(name = "playCount") val playCount: Int,
)

/**
 * One song played inside a span: its plays and the genres stored on its `song` row.
 * [hasSong] is false when no `song` row exists, so there is nothing a genre lookup could write to.
 */
data class SongPlaysGenres(
    @ColumnInfo(name = "videoId") val videoId: String,
    @ColumnInfo(name = "plays") val plays: Int,
    @ColumnInfo(name = "hasSong") val hasSong: Boolean,
    @ColumnInfo(name = "genres") val genres: List<SongGenre>?,
)

/**
 * Everything played of one artist, on every device. [firstPlayed] is a `LocalDateTime` for the same
 * reason as in [PlaybackSample]; it is null when the artist was never played.
 */
data class ArtistListening(
    @ColumnInfo(name = "plays") val plays: Int,
    @ColumnInfo(name = "seconds") val seconds: Long,
    @ColumnInfo(name = "firstPlayed") val firstPlayed: LocalDateTime?,
)
