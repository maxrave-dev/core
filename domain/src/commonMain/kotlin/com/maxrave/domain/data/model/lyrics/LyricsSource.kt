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

package com.maxrave.domain.data.model.lyrics

/** Where lyrics come from. [id] is the name settings store; never rename one. */
enum class LyricsSource(
    val id: String,
    /** Whether it can time single words, for at least part of its songs. */
    val hasWordTimes: Boolean,
) {
    SIMPMUSIC("simpmusic", true),
    SPOTIFY("spotify", false),
    LRCLIB("lrclib", true),
    BETTER_LYRICS("better_lyrics", true),
    LRC_RED("lrc_red", true),
    KUGOU("kugou", true),
    NETEASE("netease", true),
    YOUTUBE("youtube", false),
}

/** One row of the user's list. Sources are asked from the top down; one that is off is never asked. */
data class LyricsSourceSetting(
    val source: LyricsSource,
    val enabled: Boolean,
)

/** Reads and writes the user's list as settings keep it: `simpmusic:1,lrclib:0,…`, in order. */
object LyricsSourceOrder {
    /** The four a user could pick as the main provider before there was a list. */
    private val MAIN_PROVIDERS = listOf(LyricsSource.SIMPMUSIC, LyricsSource.YOUTUBE, LyricsSource.LRCLIB, LyricsSource.BETTER_LYRICS)

    /**
     * The list in [stored]. Someone who never changed it gets the [mainProvider] they had picked on top and
     * the rest below it. YouTube's captions are often machine-made, so they stay off unless picked.
     *
     * A source [stored] does not know (added by a later version) goes to the bottom, and an unknown name is
     * dropped. Spotify has a switch of its own in the Spotify section, so [spotifyOn] decides its row.
     */
    fun read(
        stored: String?,
        mainProvider: String,
        spotifyOn: Boolean,
    ): List<LyricsSourceSetting> {
        val main = LyricsSource.entries.firstOrNull { it.id == mainProvider } ?: LyricsSource.SIMPMUSIC
        val known =
            stored
                .orEmpty()
                .split(',')
                .mapNotNull { row ->
                    LyricsSource.entries
                        .firstOrNull { it.id == row.substringBefore(':').trim() }
                        ?.let { LyricsSourceSetting(it, row.substringAfter(':', "").trim() == "1") }
                }.distinctBy { it.source }
        val untouched = known.isEmpty()
        val added =
            LyricsSource.entries
                .filter { source -> known.none { it.source == source } }
                .sortedByDescending { untouched && it == main }
                .map { LyricsSourceSetting(it, enabled = it != LyricsSource.YOUTUBE || (untouched && it == main)) }
        return (known + added).map { if (it.source == LyricsSource.SPOTIFY) it.copy(enabled = spotifyOn) else it }
    }

    fun write(sources: List<LyricsSourceSetting>): String = sources.joinToString(",") { "${it.source.id}:${if (it.enabled) 1 else 0}" }

    /** What the old single setting would say, for a paired device still on a version that reads only that. */
    fun mainProvider(sources: List<LyricsSourceSetting>): String? =
        sources.firstOrNull { it.enabled && it.source in MAIN_PROVIDERS }?.source?.id
}
