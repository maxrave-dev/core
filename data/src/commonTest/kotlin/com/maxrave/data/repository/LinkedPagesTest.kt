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

package com.maxrave.data.repository

import com.maxrave.domain.data.model.browse.LinkedPage
import com.maxrave.domain.data.model.browse.LinkedPage.Kind.ALBUM
import com.maxrave.domain.data.model.browse.LinkedPage.Kind.PLAYLIST
import com.maxrave.domain.data.model.browse.LinkedPage.Kind.PODCAST
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals

/** The answers are YouTube Music's own, read on 2026-12-28. */
class LinkedPagesTest {
    private val asked = mutableListOf<String>()

    private fun page(
        listId: String,
        page: String? = null,
        albums: Set<String> = emptySet(),
    ) = runBlocking {
        asked.clear()
        linkedPage(
            listId,
            pageOf = { list ->
                asked += "page $list"
                page
            },
            albumsOf = { list ->
                asked += "albums $list"
                albums
            },
        )
    }

    @Test
    fun whatYouTubeAnswersIsThePage() {
        assertEquals(LinkedPage(ALBUM, "MPREb_Db7aiutHQij"), page("OLAK5uy_njw", page = "MPREb_Db7aiutHQij"))
        assertEquals(LinkedPage(PODCAST, "MPSPPLEbAH"), page("PLEbAH", page = "MPSPPLEbAH"))
        assertEquals(LinkedPage(PLAYLIST, "VLPLDIoU"), page("PLDIoU", page = "VLPLDIoU"))
        assertEquals(LinkedPage(PLAYLIST, "VLPLDIoU"), page("VLPLDIoU", page = "VLPLDIoU"))
        assertEquals(listOf("page PLDIoU"), asked)
    }

    @Test
    fun anAlbumYouTubeCallsAPlaylistIsKnownByItsSongs() {
        assertEquals(LinkedPage(ALBUM, "MPREb_44onkisN6uK"), page("OLAK5uy_mey", page = "VLOLAK5uy_mey", albums = setOf("MPREb_44onkisN6uK")))
        // A chart names no album, an artist's top songs many.
        assertEquals(LinkedPage(PLAYLIST, "VLOLAK5uy_mzY"), page("OLAK5uy_mzY", page = "VLOLAK5uy_mzY"))
        assertEquals(LinkedPage(PLAYLIST, "VLOLAK5uy_nbM"), page("OLAK5uy_nbM", page = "VLOLAK5uy_nbM", albums = setOf("MPREb_1", "MPREb_2")))
    }

    @Test
    fun whatTheIdSaysNeedsNoAnswer() {
        val pages =
            listOf("RDAMVM4NRXx6U8ABQ", "RDEMPZfqT6BD", "RDATv4NRXx6U8ABQ", "RDTMAK5uy_1").associateWith { LinkedPage(PLAYLIST, it) } +
                mapOf(
                    "VLRDAMVM4NRXx6U8ABQ" to LinkedPage(PLAYLIST, "RDAMVM4NRXx6U8ABQ"),
                    "MPSPPLEbAH" to LinkedPage(PODCAST, "MPSPPLEbAH"),
                    "RDCLAK5uy_l5v" to LinkedPage(PLAYLIST, "VLRDCLAK5uy_l5v"),
                    "LM" to LinkedPage(PLAYLIST, "VLLM"),
                )
        for ((list, expected) in pages) {
            assertEquals(expected, page(list), list)
            assertEquals(emptyList<String>(), asked, list)
        }
    }

    @Test
    fun withoutAnAnswerItOpensAsAPlaylist() {
        assertEquals(LinkedPage(PLAYLIST, "VLPLDIoU"), page("PLDIoU"))
        assertEquals(LinkedPage(PLAYLIST, "VLOLAK5uy_njw"), page("OLAK5uy_njw"))
        assertEquals(listOf("page OLAK5uy_njw"), asked)
        // A list that is not there leads YouTube to its home page.
        assertEquals(LinkedPage(PLAYLIST, "VLOLAK5uy_aaa"), page("OLAK5uy_aaa", page = "FEmusic_home"))
        assertEquals(listOf("page OLAK5uy_aaa"), asked)
    }
}
