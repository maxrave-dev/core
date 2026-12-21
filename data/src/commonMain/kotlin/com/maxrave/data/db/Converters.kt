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

package com.maxrave.data.db

import androidx.room.ProvidedTypeConverter
import androidx.room.TypeConverter
import com.maxrave.domain.data.model.browse.album.Track
import com.maxrave.domain.data.model.genre.SongGenre
import com.maxrave.domain.data.model.metadata.Line
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toInstant
import kotlinx.datetime.toLocalDateTime
import kotlinx.serialization.json.Json
import kotlin.time.ExperimentalTime
import kotlin.time.Instant

@ProvidedTypeConverter
class Converters {
    // Json serialization for Room
    val json =
        Json {
            ignoreUnknownKeys = true
            encodeDefaults = true
            explicitNulls = false
        }

    @TypeConverter
    fun fromString(value: String?): List<String>? =
        try {
            value?.let { json.decodeFromString<List<String>>(it) }
        } catch (e: Exception) {
            e.printStackTrace()
            null
        }

    @TypeConverter
    fun fromArrayList(list: List<String>?): String? = list?.let { json.encodeToString(it) }

    @TypeConverter
    fun fromStringToSongGenres(value: String?): List<SongGenre>? =
        try {
            value?.let { json.decodeFromString<List<SongGenre>>(it) }
        } catch (e: Exception) {
            e.printStackTrace()
            null
        }

    @TypeConverter
    fun fromSongGenres(list: List<SongGenre>?): String? = list?.let { json.encodeToString(it) }

    @TypeConverter
    fun fromStringToListTrack(value: String?): List<Track>? =
        try {
            value?.let {
                json.decodeFromString<List<Track>>(value)
            }
        } catch (e: Exception) {
            e.printStackTrace()
            null
        }

    @TypeConverter
    fun fromListTrackToString(list: List<Track>?): String? =
        list?.let {
            json.encodeToString(it)
        }

    @TypeConverter
    fun fromListLineToString(list: List<Line>?): String? =
        list?.let {
            json.encodeToString(it)
        }

    @TypeConverter
    fun fromStringToListLine(value: String?): List<Line>? =
        try {
            value?.let {
                json.decodeFromString<List<Line>>(value)
            }
        } catch (e: Exception) {
            e.printStackTrace()
            null
        }

    @TypeConverter
    fun fromStringNull(value: String?): List<String?>? =
        try {
            value?.let {
                json.decodeFromString<List<String?>>(value)
            }
        } catch (e: Exception) {
            e.printStackTrace()
            null
        }

    @TypeConverter
    fun fromArrayListNull(list: List<String?>?): String? =
        list?.let {
            json.encodeToString(it)
        }

    @OptIn(ExperimentalTime::class)
    @TypeConverter
    fun fromTimestamp(value: Long?): LocalDateTime? =
        if (value != null) {
            Instant.fromEpochMilliseconds(value).toLocalDateTime(TimeZone.UTC)
        } else {
            null
        }

    @OptIn(ExperimentalTime::class)
    @TypeConverter
    fun dateToTimestamp(date: LocalDateTime?): Long? = date?.toInstant(TimeZone.UTC)?.toEpochMilliseconds()

    @TypeConverter
    fun fromListMapToString(list: List<Map<String, String>>): String = json.encodeToString(list)

    @TypeConverter
    fun fromStringToListMap(value: String): List<Map<String, String>> = json.decodeFromString(value)
}