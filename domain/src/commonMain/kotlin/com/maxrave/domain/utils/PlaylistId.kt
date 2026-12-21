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

/**
 * Prefixes of YouTube Music playlist ids that are really radios: YouTube keeps generating tracks
 * for them and never stops handing out a continuation token, so their track list has no end.
 *
 * - `RDAMVM` — radio seeded from a video
 * - `RDEM`   — radio seeded from an endpoint
 * - `RDAT`   — artist radio
 * - `RDTM`   — personalised mixes such as Replay Mix, Supermix and Discover Mix (`RDTMAK5uy_…`)
 *
 * Deliberately not the bare `RD` prefix: `RDCLAK5uy_…` is a curated YouTube Music playlist with a
 * finite track list, and calling it a radio would hide its download button.
 */
private val RADIO_PLAYLIST_ID_PREFIXES = listOf("RDAMVM", "RDEM", "RDAT", "RDTM")

private val RADIO_MIX_ID_PREFIXES = listOf("RDAT", "RDTM")

/**
 * Whether this playlist id belongs to a radio. Anything paging through such a playlist must stop
 * on its own terms — waiting for YouTube to run out of continuations never happens.
 */
fun String.isRadioPlaylistId(): Boolean = RADIO_PLAYLIST_ID_PREFIXES.any { startsWith(it) }

/**
 * Whether this id is a queue YouTube put together rather than one the user picked: any radio, and
 * the curated mixes too.
 *
 * Deliberately the bare `RD` prefix, which is wider than [isRadioPlaylistId] on purpose — that one
 * excludes `RDCLAK5uy_…` so a curated mix keeps its download button, but for deciding whether a
 * queue was auto-generated a mix counts exactly like a radio.
 *
 * The `VL` is stripped first because a queue's `playlistId` is the id YouTube plays from and never
 * wears that prefix, while the same radio stored in the library is browsed as `VLRDAMVM…`.
 */
fun String.isRadioQueueId(): Boolean = removePrefix("VL").startsWith("RD")

/**
 * Whether a queue playing from this id never reaches an end: any radio or mix, minus the curated
 * `RDCLAK5uy_…` playlists, whose track list is finite.
 *
 * Wider than [isRadioPlaylistId], which only knows the prefixes it lists and so misses radios such
 * as the `RDAMPL…` a playlist's Start radio plays from.
 */
fun String.isEndlessQueueId(): Boolean = isRadioQueueId() && !removePrefix("VL").startsWith("RDCLAK")

fun String.isRadioMix(): Boolean = RADIO_MIX_ID_PREFIXES.any { startsWith(it) }
/**
 * The queue id of the local Replay Mix: the songs played most in the last week, then the last
 * month, built on the device. It is never a YouTube id and must never be sent to YouTube.
 *
 * It starts with `RD` so [isEndlessQueueId] calls it what it is, a radio: the players extend it with
 * the radio of its last track once the list runs out, whether or not Endless queue is on.
 */
const val REPLAY_MIX_PLAYLIST_ID = "RDSIMPMUSICREPLAY"
