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

package com.maxrave.domain.utils

import com.maxrave.domain.data.model.streams.YouTubeWatchEndpoint.WatchEndpointMusicSupportedConfigs.WatchEndpointMusicConfig.Companion.MUSIC_VIDEO_TYPE_ATV

/**
 * YouTube says what a track actually is in exactly one place —
 * `watchEndpoint.watchEndpointMusicSupportedConfigs.watchEndpointMusicConfig.musicVideoType` — and
 * every question about audio-vs-video is answered from that string here, so the comparison is
 * spelled once instead of at each call site.
 *
 * Lives in `core/domain` because that is the only module both `core/service/kotlinYtmusicScraper`
 * and `core/data` already depend on; putting it in either of those would invert an existing edge.
 *
 * `null` means YouTube did not say, which is not the same as "audio". It is deliberately never
 * folded into an answer: a response that simply omitted the config must not be recorded as a
 * definite type, because that invented label then outlives the response that lacked it.
 */
object MusicVideoType {
    /**
     * True only when YouTube named a type and it is not the audio one — the same call Metrolist's
     * `isVideoSong` makes, kept identical because the constants here share its lineage.
     *
     * Note this resolves an unknown to false, so it answers "known to be a video", not "not known to
     * be audio". ytmusicapi resolves the same unknown the other way (`.get(video_type or "",
     * "video")`); callers that care which way an unknown falls must branch on [isKnown] first
     * rather than assuming this one.
     *
     * Every predicate here runs its argument through [normalize] first, because these are handed
     * `song.videoType` straight from the database — where older builds stored invented labels like
     * `"Song"`, `"video"` and even a view count. Comparing those raw would call all of them videos.
     */
    fun isVideoSong(musicVideoType: String?): Boolean = normalize(musicVideoType)?.let { it != MUSIC_VIDEO_TYPE_ATV } == true

    /** True only when YouTube explicitly said this is the audio version. */
    fun isAudio(musicVideoType: String?): Boolean = normalize(musicVideoType) == MUSIC_VIDEO_TYPE_ATV

    /** Whether YouTube reported a type at all. */
    fun isKnown(musicVideoType: String?): Boolean = normalize(musicVideoType) != null

    /**
     * Keeps [musicVideoType] only if it is one of YouTube's own `MUSIC_VIDEO_TYPE_*` values,
     * otherwise null. Anything reaching the app from outside the API — an import file, or a row
     * written by an older build that stored an invented label — goes through here so the column
     * holds either a real type or nothing.
     */
    fun normalize(musicVideoType: String?): String? = musicVideoType?.takeIf { it.startsWith(PREFIX) }

    /** Podcast episodes carry their own variants, e.g. `MUSIC_VIDEO_TYPE_PODCAST_EPISODE`. */
    fun isPodcast(musicVideoType: String?): Boolean = normalize(musicVideoType)?.contains("PODCAST") == true

    private const val PREFIX = "MUSIC_VIDEO_TYPE_"
}
