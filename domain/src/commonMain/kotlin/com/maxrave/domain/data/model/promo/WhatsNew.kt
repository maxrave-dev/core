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

package com.maxrave.domain.data.model.promo

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray

/**
 * What a release brought, page by page: shown once to everybody who updates to it, and always before the
 * launch banners ([Promo]), which are not looked at until it has been seen. Its pages are an entry of the
 * same `promos` block, so they can be changed after the release. Both UIs read it here.
 */
object WhatsNew {
    /** The release this build has a What's new for. The entry has to name the same one. */
    const val VERSION = "3.0.0"

    /**
     * Holds [VERSION] once it has been seen; a fresh install has nothing to catch up on and stores it at
     * once. Dev builds keep their own, like [Promo.shownKey].
     */
    fun seenKey(isDevBuild: Boolean) = if (isDevBuild) "whats_new_seen_dev" else "whats_new_seen"

    fun isSeen(stored: String?) = stored == VERSION

    /** [changelog] is null as long as the entry has no `https://` link. */
    data class Offer(
        val id: String,
        val changelog: String?,
        val pages: List<Page>,
    )

    /** [title] is for screen readers: what a page says is part of its picture. */
    data class Page(
        val picture: String,
        val title: String,
    )

    /**
     * The entry for this build in the saved `promos` [block], or null as long as there is none. A page is left
     * out when it has no picture or needs something this device lacks or this build does not know.
     */
    fun offer(
        block: String?,
        language: String,
        hasWatch: Boolean,
    ): Offer? {
        val entries = block?.let { runCatching { json.parseToJsonElement(it).jsonArray }.getOrNull() } ?: return null
        // One by one, so that an entry written with a wrong type goes alone.
        return entries.firstNotNullOfOrNull { entry ->
            runCatching { json.decodeFromJsonElement(WhatsNewEntry.serializer(), entry) }
                .getOrNull()
                ?.toOffer(language.substringBefore('-'), hasWatch)
        }
    }
}

private val json = Json { ignoreUnknownKeys = true }

private const val PLACEMENT = "whats_new"
private const val NEEDS_WATCH = "watch"

@Serializable
private data class WhatsNewEntry(
    val id: String? = null,
    val placement: String? = null,
    val version: String? = null,
    val link: String? = null,
    val pages: List<WhatsNewEntryPage> = emptyList(),
)

/** [image] and [title] by language code; "en" stands in for any language without its own. */
@Serializable
private data class WhatsNewEntryPage(
    val image: Map<String, String> = emptyMap(),
    val title: Map<String, String> = emptyMap(),
    val requires: List<String> = emptyList(),
)

private fun WhatsNewEntry.toOffer(
    language: String,
    hasWatch: Boolean,
): WhatsNew.Offer? {
    if (placement != PLACEMENT || version != WhatsNew.VERSION || id.isNullOrBlank()) return null
    val usable =
        pages
            .filter { page -> page.requires.all { it == NEEDS_WATCH && hasWatch } }
            .mapNotNull { page ->
                page.image.inLanguage(language)?.let { WhatsNew.Page(picture = it, title = page.title.inLanguage(language).orEmpty()) }
            }
    if (usable.isEmpty()) return null
    return WhatsNew.Offer(id = id, changelog = link?.takeIf { it.startsWith("https://", ignoreCase = true) }, pages = usable)
}

private fun Map<String, String>.inLanguage(language: String): String? =
    get(language)?.takeUnless { it.isBlank() } ?: get("en")?.takeUnless { it.isBlank() }
