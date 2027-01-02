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

package com.maxrave.domain.data.model

import com.maxrave.domain.data.model.promo.Promo
import com.maxrave.domain.data.model.promo.WhatsNew
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class WhatsNewTest {
    private fun page(
        name: String,
        more: String = "",
    ) = """{"image": {"en": "https://e/$name.jpg"}, "title": {"en": "$name"}$more}"""

    private fun entry(
        pages: String = page("agent"),
        version: String = WhatsNew.VERSION,
        more: String = """, "link": "https://e/post"""",
    ) = """{"id": "news", "placement": "whats_new", "version": "$version", "pages": [$pages]$more}"""

    private fun offer(
        block: String?,
        language: String = "en",
        hasWatch: Boolean = true,
    ) = WhatsNew.offer(block, language, hasWatch)

    @Test
    fun only_this_release_counts_as_seen() {
        assertTrue(WhatsNew.isSeen(WhatsNew.VERSION))
        listOf(null, "", "2.9.0").forEach { assertFalse(WhatsNew.isSeen(it), "$it") }
        assertNotEquals(WhatsNew.seenKey(isDevBuild = true), WhatsNew.seenKey(isDevBuild = false))
        assertNotEquals(Promo.shownKey(isDevBuild = false), WhatsNew.seenKey(isDevBuild = false))
    }

    @Test
    fun the_entry_is_found_among_the_banners() {
        val banner = """{"id": "wrapped", "image": {"en": "https://e/w.jpg"}, "link": "simpmusic://library"}"""
        val found = offer("[$banner, ${entry("${page("agent")}, ${page("queue")}")}]")
        assertEquals(
            WhatsNew.Offer(
                id = "news",
                changelog = "https://e/post",
                pages = listOf(WhatsNew.Page("https://e/agent.jpg", "agent"), WhatsNew.Page("https://e/queue.jpg", "queue")),
            ),
            found,
        )
    }

    @Test
    fun nothing_usable_is_as_good_as_no_entry_yet() {
        listOf(
            null,
            "",
            "nonsense",
            """{"id": "news"}""",
            "[]",
            "[${entry(version = "2.9.0")}]",
            "[${entry(pages = "")}]",
            "[${entry(pages = """{"title": {"en": "no picture"}}""")}]",
            "[${entry(pages = "3")}]",
            "[${entry().replace("whats_new", "lyrics")}]",
            "[${entry().replace("\"news\"", "\"\"")}]",
        ).forEach { assertNull(offer(it), "$it") }
        // A broken one takes nothing down with it.
        assertEquals("news", offer("[${entry(pages = "3")}, 5, ${entry()}]")?.id)
    }

    @Test
    fun a_page_needs_what_it_asks_for() {
        val pages = "${page("agent")}, ${page("wear", """, "requires": ["watch"]""")}, ${page("later", """, "requires": ["a_new_thing"]""")}"
        assertEquals(listOf("agent", "wear"), offer("[${entry(pages)}]", hasWatch = true)?.pages?.map { it.title })
        assertEquals(listOf("agent"), offer("[${entry(pages)}]", hasWatch = false)?.pages?.map { it.title })
    }

    @Test
    fun a_page_is_in_the_readers_language_or_in_english() {
        val block = """[${entry("""{"image": {"en": "https://e/en.jpg", "vi": "https://e/vi.jpg", "fr": " "}, "title": {"en": "en", "vi": "vi"}}""")}]"""
        listOf("vi" to "vi", "vi-VN" to "vi", "fr" to "en", "de" to "en").forEach { (language, expected) ->
            assertEquals(WhatsNew.Page("https://e/$expected.jpg", expected), offer(block, language)?.pages?.single(), language)
        }
    }

    @Test
    fun only_a_web_page_is_a_changelog() {
        listOf("", """, "link": "simpmusic://analytics"""", """, "link": "http://e"""").forEach {
            val found = offer("[${entry(more = it)}]")
            assertEquals("news", found?.id)
            assertNull(found?.changelog)
        }
    }
}
