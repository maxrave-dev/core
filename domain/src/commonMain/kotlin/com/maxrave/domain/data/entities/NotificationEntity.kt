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

@Entity(tableName = "notification")
data class NotificationEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val channelId: String,
    val thumbnail: String? = null,
    val name: String,
    val single: List<Map<String, String>> = listOf(),
    val album: List<Map<String, String>> = listOf(),
    val time: LocalDateTime = now(),
    // Discriminates an artist-release notification from an RSS blog-post one.
    // @ColumnInfo(defaultValue) is REQUIRED: Room AutoMigration adds this NOT NULL column and
    // needs a SQL default to backfill existing rows (the Kotlin default alone is not enough).
    // Every pre-existing row therefore becomes an artist notification.
    @ColumnInfo(defaultValue = "artist")
    val type: String = TYPE_ARTIST,
    // Blog-only fields (null on artist rows). `link` doubles as the dedup key.
    val link: String? = null,
    val description: String? = null,
) {
    companion object {
        const val TYPE_ARTIST = "artist"
        const val TYPE_BLOG = "blog"
    }
}