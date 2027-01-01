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

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.PrimaryKey
import com.maxrave.domain.extension.now
import kotlinx.datetime.LocalDateTime

@Entity(tableName = "new_format")
data class NewFormatEntity(
    @PrimaryKey val videoId: String,
    val itag: Int,
    val mimeType: String?,
    val codecs: String?,
    val bitrate: Int?,
    val sampleRate: Int?,
    val contentLength: Long?,
    val loudnessDb: Float?,
    val lengthSeconds: Int?,
    val playbackTrackingVideostatsPlaybackUrl: String?,
    val playbackTrackingAtrUrl: String?,
    val playbackTrackingVideostatsWatchtimeUrl: String?,
    @ColumnInfo(name = "expired_time", defaultValue = "0")
    val expiredTime: LocalDateTime = now(),
    val cpn: String?,
    val audioUrl: String? = null,
    val videoUrl: String? = null,
    // AutoMix metadata from Tidal (populated when 320kbps stream is fetched)
    @ColumnInfo(defaultValue = "NULL")
    val bpm: Int? = null,
    @ColumnInfo(name = "music_key", defaultValue = "NULL")
    val musicKey: String? = null,
    @ColumnInfo(defaultValue = "NULL")
    val keyScale: String? = null,
)