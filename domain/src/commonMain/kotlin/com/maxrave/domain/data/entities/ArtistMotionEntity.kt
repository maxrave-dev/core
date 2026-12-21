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

package com.maxrave.domain.data.entities

import androidx.room.Entity
import androidx.room.PrimaryKey

/**
 * Apple Music's animated artist artwork, cached per YouTube channel.
 *
 * A row means "this artist has been asked about", **not** "this artist has a video": AM carries
 * motion for roughly three artists in five, so without a negative cache the two requests behind it
 * would run again on every visit to the page of an artist that has none.
 *
 * The urls stored are already resolved down to a single rendition, the way the album path stores
 * its own in `song.canvasUrl` — so neither player has to pick from the ladder, and the two
 * platforms cannot disagree about which one to play.
 */
@Entity(tableName = "artist_motion")
data class ArtistMotionEntity(
    @PrimaryKey(autoGenerate = false)
    val channelId: String,
    /** `motionArtistSquare1x1` — the square header a portrait window draws. */
    val squareVideoUrl: String? = null,
    val squareThumbUrl: String? = null,
    /** `motionArtistWide16x9` — the banner-shaped header a landscape window draws. */
    val wideVideoUrl: String? = null,
    val wideThumbUrl: String? = null,
    /** Epoch millis of the lookup, so an artist AM has animated since is eventually asked again. */
    val fetchedAt: Long,
)
