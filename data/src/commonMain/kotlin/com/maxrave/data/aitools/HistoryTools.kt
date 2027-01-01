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

package com.maxrave.data.aitools

import com.maxrave.domain.data.model.aitools.AiToolAccess
import com.maxrave.domain.extension.now
import com.maxrave.domain.manager.DataStoreManager
import com.maxrave.domain.repository.AlbumRepository
import com.maxrave.domain.repository.AnalyticsRepository
import com.maxrave.domain.repository.ArtistRepository
import com.maxrave.domain.repository.SongRepository
import com.maxrave.domain.utils.Resource
import com.maxrave.domain.utils.toTrack
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.flow.lastOrNull
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.atTime
import kotlinx.datetime.daysUntil
import kotlinx.datetime.minus
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

private const val LONGEST_DAYS = 366

/** The last nanosecond of a day that a play can stand at: they are stored to the millisecond. */
private const val DAY_END_NANOS = 999_000_000

private val PERIODS = listOf("week", "month", "year")
private val STATS_KINDS = listOf("summary", "songs", "artists", "albums", "genres", "plays", "days")

/** What has been listened to, as Analytics counts it. */
internal class HistoryTools(
    private val analytics: AnalyticsRepository,
    private val songs: SongRepository,
    private val artists: ArtistRepository,
    private val albums: AlbumRepository,
    private val dataStore: DataStoreManager,
) {
    val tools =
        listOf(
            ToolEntry(
                aiTool(
                    "listening_stats",
                    "Listening statistics",
                    "What the user listened to in a period: totals, the songs, artists, albums or genres played most, each play with its time, " +
                        "or how much was played each day, to draw it. " +
                        "Counted on this device and those it syncs with.",
                    AiToolAccess.HISTORY,
                    readOnly = true,
                    takes =
                        mapOf(
                            "period" to
                                takesWord(PERIODS, "week: the last 7 days. month: the last 30. year: since 1 January. week when left out"),
                            "from" to takesText("The first day, like 2026-01-31, together with to instead of a period"),
                            "to" to takesText("The last day. $LONGEST_DAYS days at most"),
                            "kind" to takesWord(STATS_KINDS, "What to tell. summary when left out"),
                            "limit" to takesWhole(1..100, "How many at most, but for summary and days. 10 when left out"),
                            "offset" to takesWhole(0..1_000_000, "plays: how many to pass over, newest first. 0 when left out"),
                        ),
                ),
                ::stats,
            ),
        )

    private suspend fun stats(call: ToolCall): JsonObject {
        val kind = call.arguments.word("kind", STATS_KINDS) ?: STATS_KINDS.first()
        val limit = call.arguments.whole("limit", 1..100) ?: 10
        val offset = call.arguments.whole("offset", 0..1_000_000)
        if (offset != null && kind != "plays") fail("offset goes with kind plays")
        val (first, last) = days(call.arguments)
        if (dataStore.localTrackingEnabled.first() != DataStoreManager.TRUE) {
            fail("SimpMusic keeps no listening history. The user can turn on \"Local tracking listening history\" in its settings")
        }
        val start = first.atTime(0, 0)
        val end = last.atTime(23, 59, 59, DAY_END_NANOS)
        val head: JsonObjectBuilder.() -> Unit = {
            put("from", first.toString())
            put("to", last.toString())
        }
        if (kind == "summary") return summary(start, end, head)
        if (kind == "plays") return plays(start, end, offset ?: 0, limit, head)
        if (kind == "days") {
            val days = analytics.getPlays(start, end).groupingBy { it.timestamp.date }.eachCount()
            val items =
                days.entries.sortedBy { it.key }.map { (day, plays) ->
                    buildJsonObject {
                        put("date", day.toString())
                        put("plays", plays)
                    }
                }
            return itemsJson(items, more = false, head)
        }
        val items =
            when (kind) {
                "songs" ->
                    analytics.queryTopPlayedSongsInRange(start, end).lastOrNull().orEmpty().upTo(limit) { row ->
                        songs.getSongById(row.videoId).firstOrNull()?.toTrack()?.toJson { plays(row.playCount, row.totalListeningTime) }
                    }
                "artists" ->
                    analytics.queryTopArtistsWithTimeInRange(start, end).lastOrNull().orEmpty().upTo(limit) { row ->
                        artistName(row.channelId)?.let { name ->
                            itemJson(AiItemId.Kind.ARTIST, row.channelId, name) { plays(row.playCount, row.totalListeningTime) }
                        }
                    }
                "albums" ->
                    analytics.queryTopAlbumsInRange(start, end).lastOrNull().orEmpty().upTo(limit) { row ->
                        albums.getAlbum(row.albumBrowseId).firstOrNull()?.let { album ->
                            itemJson(AiItemId.Kind.ALBUM, album.browseId, album.title, album.artistName.orEmpty().joinToString()) {
                                put("plays", row.playCount)
                            }
                        }
                    }
                // Only what is stored: looking the missing ones up is what the Analytics page does while it is open.
                else ->
                    analytics.getGenreStats(start, end).rows.take(limit).map { row ->
                        buildJsonObject {
                            put("name", row.label)
                            put("plays", row.plays)
                        }
                    }
            }
        return itemsJson(items, more = false, head)
    }

    /** Each play by itself, newest first. The song's row can be gone by now, and then only its id is left. */
    private suspend fun plays(
        start: LocalDateTime,
        end: LocalDateTime,
        offset: Int,
        limit: Int,
        head: JsonObjectBuilder.() -> Unit,
    ): JsonObject {
        val all = analytics.getPlays(start, end)
        val page = all.asReversed().drop(offset).take(limit)
        val rows = songs.getSongsByListVideoId(page.map { it.videoId }.distinct()).first().associateBy { it.videoId }
        val items =
            page.map { play ->
                val more: JsonObjectBuilder.() -> Unit = {
                    put("at", play.timestamp.toString())
                    put("heard_seconds", play.listenedSecond)
                }
                rows[play.videoId]?.toTrack()?.toJson(more) ?: songJson(play.videoId, "", emptyList(), null, null, false, more)
            }
        return itemsJson(items, more = all.size > offset + limit) {
            head()
            put("total", all.size)
        }
    }

    private suspend fun summary(start: LocalDateTime, end: LocalDateTime, head: JsonObjectBuilder.() -> Unit): JsonObject {
        val stats = analytics.getPeriodStats(start, end)
        return buildJsonObject {
            head()
            put("plays", stats.plays)
            put("minutes", stats.listenedSeconds / 60)
            put("songs", stats.distinctTracks)
            put("artists", stats.distinctArtists)
            put("new_artists", stats.newArtists)
            stats.busiestDay?.let {
                put("busiest_day", it.toString())
                put("busiest_day_plays", stats.busiestDayPlays)
            }
            if (stats.plays > 0) put("busiest_hour", stats.playsByHour.indices.maxBy { stats.playsByHour[it] })
        }
    }

    /** The first [limit] rows there is something to tell of: a play can outlive the song's row. */
    private suspend fun <T> List<T>.upTo(limit: Int, toJson: suspend (T) -> JsonObject?): List<JsonObject> {
        val items = mutableListOf<JsonObject>()
        for (row in this) {
            if (items.size == limit) break
            toJson(row)?.let { items += it }
        }
        return items
    }

    private fun JsonObjectBuilder.plays(count: Int, seconds: Long) {
        put("plays", count)
        put("minutes", seconds / 60)
    }

    /** A radio credits artists nobody ever opened. Asked for, but not stored: reading leaves no trace. */
    private suspend fun artistName(id: String): String? {
        if (id.isBlank()) return null
        artists.getArtistById(id).firstOrNull()?.let { return it.name }
        return artists.getArtistData(id).firstOrNull()?.takeIf { it is Resource.Success }?.data?.name
    }

    private fun days(arguments: ToolArguments): Pair<LocalDate, LocalDate> {
        val first = arguments.date("from")
        val last = arguments.date("to")
        val today = now().date
        if (first == null && last == null) {
            return when (arguments.word("period", PERIODS)) {
                "month" -> today.minus(29, DateTimeUnit.DAY) to today
                "year" -> LocalDate(today.year, 1, 1) to today
                else -> today.minus(6, DateTimeUnit.DAY) to today
            }
        }
        if (first == null || last == null) fail("from and to go together: give both, or a period")
        if (first > last) fail("from is later than to")
        if (first.daysUntil(last) >= LONGEST_DAYS) fail("from and to can be $LONGEST_DAYS days apart at most")
        return first to last
    }
}
