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

package com.maxrave.domain.data.model.analytics

import com.maxrave.domain.data.entities.analytics.query.SongPlaysGenres
import com.maxrave.domain.data.model.genre.SongGenre
import kotlin.test.Test
import kotlin.test.assertEquals

class GenreStatsTest {
    private val pop = SongGenre("G11bydln0qkE", "Adult Pop")
    private val rock = SongGenre("G05bt6jE", "Pop rock")

    private fun song(
        id: String,
        plays: Int,
        genres: List<SongGenre>?,
        hasSong: Boolean = true,
    ) = SongPlaysGenres(videoId = id, plays = plays, hasSong = hasSong, genres = genres)

    @Test
    fun aPlayCountsForEveryGenreOfItsSong() {
        val stats = GenreStats.from(listOf(song("a", 5, listOf(pop, rock)), song("b", 2, listOf(pop))))
        assertEquals(listOf(GenrePlays(pop.id, pop.label, 7), GenrePlays(rock.id, rock.label, 5)), stats.rows)
        assertEquals(7, stats.coveredPlays)
        assertEquals(7, stats.totalPlays)
    }

    @Test
    fun genresGroupByIdNotByLabel() {
        val stats =
            GenreStats.from(
                listOf(
                    song("a", 3, listOf(SongGenre(pop.id, "Adult Pop"))),
                    song("b", 1, listOf(SongGenre(pop.id, "Pop adulte"))),
                    song("c", 1, listOf(SongGenre(pop.id, "Adult Pop"))),
                ),
            )
        assertEquals(1, stats.rows.size)
        assertEquals(5, stats.rows.single().plays)
        // Carried by two songs against one.
        assertEquals("Adult Pop", stats.rows.single().label)
    }

    @Test
    fun aTiedLabelGoesToTheMorePlayedSongs() {
        val stats =
            GenreStats.from(
                listOf(
                    song("a", 1, listOf(SongGenre(pop.id, "Adult Pop"))),
                    song("b", 4, listOf(SongGenre(pop.id, "Pop adulte"))),
                ),
            )
        assertEquals("Pop adulte", stats.rows.single().label)
    }

    @Test
    fun coverageAndMissingSongs() {
        val stats =
            GenreStats.from(
                listOf(
                    song("tagged", 6, listOf(pop)),
                    song("none", 2, emptyList()),
                    song("unasked", 1, null),
                    song("noRow", 1, null, hasSong = false),
                ),
            )
        assertEquals(10, stats.totalPlays)
        assertEquals(6, stats.coveredPlays)
        assertEquals(60, stats.coveragePercent)
        // Only a song with a row can be looked up.
        assertEquals(1, stats.missingSongs)
    }

    @Test
    fun keepsTheTopEight() {
        val songs = (1..10).map { i -> song("s$i", i, listOf(SongGenre("G$i", "Genre $i"))) }
        val stats = GenreStats.from(songs)
        assertEquals(GenreStats.MAX_ROWS, stats.rows.size)
        assertEquals("G10", stats.rows.first().id)
    }

    @Test
    fun aDuplicatedChipOnOneSongCountsOnce() {
        val stats = GenreStats.from(listOf(song("a", 3, listOf(pop, pop))))
        assertEquals(3, stats.rows.single().plays)
    }
}
