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
import com.maxrave.domain.data.model.aitools.AiToolView
import com.maxrave.domain.data.model.aitools.AiToolViewKind
import com.maxrave.domain.extension.isVideo
import com.maxrave.domain.manager.DataStoreManager
import com.maxrave.domain.mediaservice.handler.MediaPlayerHandler
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** The pages that go without an id, by their names. */
private val PAGES = AiToolViewKind.entries.filter { it > AiToolViewKind.MY_PLAYLIST }.associateBy { it.name.lowercase() }

/** A server that this very call has started is there before its window. */
private val WINDOW_LIMIT = 10.seconds

/** Waits for the window, which alone collects this. */
internal suspend fun MutableSharedFlow<*>.awaitWindow() {
    withTimeoutOrNull(WINDOW_LIMIT) { subscriptionCount.first { it > 0 } } ?: fail("The window of SimpMusic is not open yet. Try again")
}

/** What the user gets to see. */
internal class ViewTools(
    private val catalog: Catalog,
    private val handler: MediaPlayerHandler,
    private val dataStore: DataStoreManager,
    private val views: MutableSharedFlow<AiToolView>,
) {
    val tools =
        listOf(
            ToolEntry(
                aiTool(
                    "show_in_app",
                    "Show in SimpMusic",
                    "Open something in SimpMusic's own window, in front of the user: an album, an artist, a playlist or a podcast by its id, " +
                        "or a page of the app. It plays nothing, and you do not get to read what is on the page.",
                    AiToolAccess.VIEW,
                    readOnly = false,
                    takes =
                        mapOf(
                            "id" to takesText("An album:, artist:, playlist:, podcast:, my_playlist: or library: id. $IDS_FROM"),
                            "page" to
                                takesWord(
                                    PAGES.keys.toList(),
                                    "A page, in the place of an id. queue, lyrics and video are of what plays now, analytics is what the user listened to",
                                ),
                        ),
                ),
                ::show,
            ),
        )

    private suspend fun show(call: ToolCall): JsonObject {
        val id = call.arguments.id("id")
        val page = call.arguments.word("page", PAGES.keys.toList())
        if ((id == null) == (page == null)) fail("show_in_app takes either id or page")
        val view = if (id != null) viewOf(call, id) else viewOf(PAGES.getValue(page.required("page")))
        views.awaitWindow()
        call.check()
        views.emit(view)
        return buildJsonObject { put("sent", true) }
    }

    private suspend fun viewOf(call: ToolCall, asked: AiItemId): AiToolView {
        val id = catalog.settled(call, asked)
        catalog.admit(call, id)
        val kind =
            when (id.kind) {
                AiItemId.Kind.SONG -> fail("A song has no page of its own. To play it use play")
                AiItemId.Kind.ALBUM -> AiToolViewKind.ALBUM
                AiItemId.Kind.ARTIST -> AiToolViewKind.ARTIST
                AiItemId.Kind.PLAYLIST -> AiToolViewKind.PLAYLIST
                AiItemId.Kind.PODCAST -> AiToolViewKind.PODCAST
                AiItemId.Kind.LIBRARY -> AiToolViewKind.LIBRARY
                AiItemId.Kind.MY_PLAYLIST -> AiToolViewKind.MY_PLAYLIST.also { catalog.myPlaylist(id.value.toLong()) }
            }
        return AiToolView(kind, id.value)
    }

    /** Refused where the window has nothing to show. */
    private suspend fun viewOf(page: AiToolViewKind): AiToolView {
        val playing = handler.nowPlayingState.value.mediaItem
        when (page) {
            AiToolViewKind.ANALYTICS ->
                if (dataStore.localTrackingEnabled.first() != DataStoreManager.TRUE) {
                    fail("There is no such page while \"Local tracking listening history\" is off in SimpMusic's settings")
                }

            AiToolViewKind.QUEUE, AiToolViewKind.LYRICS -> if (playing.mediaId.isEmpty()) fail("Nothing is playing")

            AiToolViewKind.VIDEO ->
                if (!playing.isVideo() || dataStore.watchVideoInsteadOfPlayingAudio.first() != DataStoreManager.TRUE) {
                    fail("What plays now has no video, or videos are off in SimpMusic's settings")
                }

            else -> Unit
        }
        return AiToolView(page)
    }
}
