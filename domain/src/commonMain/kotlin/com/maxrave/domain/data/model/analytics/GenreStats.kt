package com.maxrave.domain.data.model.analytics

import com.maxrave.domain.data.entities.analytics.query.SongPlaysGenres

/** One genre's plays inside a span. [id] is the stable `G…E` id; [label] is what is printed. */
data class GenrePlays(
    val id: String,
    val label: String,
    val plays: Int,
)

/**
 * The genres played inside a span.
 *
 * A play counts for every genre of its song, the way a play already counts for every artist of its
 * song, so [rows] do not add up to [totalPlays]. [coveredPlays] are the plays whose song carries at
 * least one genre; [missingSongs] are songs with a `song` row whose genres were never looked up.
 */
data class GenreStats(
    val rows: List<GenrePlays> = emptyList(),
    val coveredPlays: Int = 0,
    val totalPlays: Int = 0,
    val missingSongs: Int = 0,
) {
    /** Share of plays a genre could be given, 0..100. */
    val coveragePercent: Int
        get() = if (totalPlays <= 0) 0 else ((coveredPlays * 100L) / totalPlays).toInt()

    companion object {
        const val MAX_ROWS = 8

        /**
         * Groups [songs] by genre id. The label of an id is the one most of its songs carry; a tie
         * goes to the label of the more played songs, so the chart never flips between two spellings.
         */
        fun from(songs: List<SongPlaysGenres>): GenreStats {
            val playsById = LinkedHashMap<String, Int>()
            // id -> label -> (songs carrying it, plays of those songs)
            val labels = HashMap<String, HashMap<String, Pair<Int, Int>>>()
            var covered = 0
            var total = 0
            var missing = 0
            songs.forEach { song ->
                total += song.plays
                val genres = song.genres
                if (genres == null) {
                    if (song.hasSong) missing++
                    return@forEach
                }
                val distinct = genres.distinctBy { it.id }
                if (distinct.isEmpty()) return@forEach
                covered += song.plays
                distinct.forEach { genre ->
                    playsById[genre.id] = (playsById[genre.id] ?: 0) + song.plays
                    val byLabel = labels.getOrPut(genre.id) { HashMap() }
                    val (count, plays) = byLabel[genre.label] ?: (0 to 0)
                    byLabel[genre.label] = (count + 1) to (plays + song.plays)
                }
            }
            val rows =
                playsById.entries
                    .map { (id, plays) ->
                        val label =
                            labels[id]
                                ?.entries
                                ?.maxWithOrNull(compareBy<Map.Entry<String, Pair<Int, Int>>> { it.value.first }.thenBy { it.value.second })
                                ?.key
                                .orEmpty()
                        GenrePlays(id = id, label = label, plays = plays)
                    }.sortedByDescending { it.plays }
                    .take(MAX_ROWS)
            return GenreStats(rows = rows, coveredPlays = covered, totalPlays = total, missingSongs = missing)
        }
    }
}
