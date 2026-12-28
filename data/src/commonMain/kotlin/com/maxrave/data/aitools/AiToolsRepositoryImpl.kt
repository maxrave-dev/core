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

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import com.maxrave.data.library.LibraryEdits
import com.maxrave.data.lyrics.SourceLyrics
import com.maxrave.data.mediaservice.OutputChoice
import com.maxrave.data.mediaservice.QueueStarter
import com.maxrave.data.search.SongFinder
import com.maxrave.domain.data.model.aitools.AiTool
import com.maxrave.domain.data.model.aitools.AiToolAccess
import com.maxrave.domain.data.model.aitools.AiToolAnswer
import com.maxrave.domain.data.model.aitools.AiToolUse
import com.maxrave.domain.data.model.aitools.AiToolView
import com.maxrave.domain.data.model.aitools.AiToolsSettings
import com.maxrave.domain.manager.DataStoreManager
import com.maxrave.domain.mediaservice.handler.MediaPlayerHandler
import com.maxrave.domain.mediaservice.player.OutputSwitcher
import com.maxrave.domain.repository.AiToolsRepository
import com.maxrave.domain.repository.AlbumRepository
import com.maxrave.domain.repository.AnalyticsRepository
import com.maxrave.domain.repository.ArtistRepository
import com.maxrave.domain.repository.AutoEqRepository
import com.maxrave.domain.repository.CommonRepository
import com.maxrave.domain.repository.EqualizerRepository
import com.maxrave.domain.repository.HomeRepository
import com.maxrave.domain.repository.ListenTogetherRepository
import com.maxrave.domain.repository.LocalPlaylistRepository
import com.maxrave.domain.repository.LyricsCanvasRepository
import com.maxrave.domain.repository.PlaylistRepository
import com.maxrave.domain.repository.PodcastRepository
import com.maxrave.domain.repository.SearchRepository
import com.maxrave.domain.repository.SongRepository
import com.maxrave.domain.repository.StreamRepository
import com.maxrave.logger.Logger
import kotlin.time.TimeSource
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.serialization.json.JsonObject

private const val TAG = "AiTools"
private const val LONGEST_NAME = 40

private val ENABLED = booleanPreferencesKey("enabled")
private val LIBRARY = booleanPreferencesKey("library")
private val HISTORY = booleanPreferencesKey("history")
private val OTHER_DEVICES = booleanPreferencesKey("other_devices")

internal class AiToolsRepositoryImpl(
    /** This install's own, in no backup: a restored one changes nothing about what is allowed here. */
    private val store: DataStore<Preferences>,
    handler: MediaPlayerHandler,
    queueStarter: QueueStarter,
    libraryEdits: LibraryEdits,
    sourceLyrics: SourceLyrics,
    dataStoreManager: DataStoreManager,
    songs: SongRepository,
    streams: StreamRepository,
    search: SearchRepository,
    albums: AlbumRepository,
    artists: ArtistRepository,
    playlists: PlaylistRepository,
    localPlaylists: LocalPlaylistRepository,
    podcasts: PodcastRepository,
    lyrics: LyricsCanvasRepository,
    analytics: AnalyticsRepository,
    listenTogether: ListenTogetherRepository,
    home: HomeRepository,
    common: CommonRepository,
    finder: SongFinder,
    equalizer: EqualizerRepository,
    autoEq: AutoEqRepository,
    outputChoice: OutputChoice,
    switcher: OutputSwitcher,
) : AiToolsRepository {
    // What a change does goes on when the caller is gone.
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    private val _uses = MutableSharedFlow<AiToolUse>(extraBufferCapacity = 64, onBufferOverflow = BufferOverflow.DROP_OLDEST)
    override val uses: SharedFlow<AiToolUse> = _uses.asSharedFlow()

    private val _views = MutableSharedFlow<AiToolView>(extraBufferCapacity = 16, onBufferOverflow = BufferOverflow.DROP_OLDEST)
    override val views: SharedFlow<AiToolView> = _views.asSharedFlow()

    private val _reordered = MutableSharedFlow<Long>(extraBufferCapacity = 16, onBufferOverflow = BufferOverflow.DROP_OLDEST)
    override val reordered: SharedFlow<Long> = _reordered.asSharedFlow()

    override val settings: Flow<AiToolsSettings> =
        store.data
            .map { stored ->
                AiToolsSettings(
                    enabled = stored[ENABLED] == true,
                    library = stored[LIBRARY] == true,
                    history = stored[HISTORY] == true,
                    otherDevices = stored[OTHER_DEVICES] == true,
                )
            }.distinctUntilChanged()

    private val entries: Map<String, ToolEntry> =
        run {
            val catalog = Catalog(songs, streams, albums, playlists, localPlaylists, podcasts, artists, analytics)
            val find = FindTools(catalog, finder, songs, streams, search, home, common, dataStoreManager)
            // Two turns, so that a long list being added never holds up a pause.
            val playing = Turn(scope)
            val listen =
                ListenTools(
                    catalog, playing, handler, queueStarter, songs, home, lyrics, sourceLyrics, listenTogether, dataStoreManager,
                )
            val sound = SoundTools(playing, handler, equalizer, autoEq, outputChoice, switcher, listenTogether, dataStoreManager)
            val library =
                LibraryTools(
                    catalog, Turn(scope), libraryEdits, songs, albums, artists, playlists, localPlaylists, podcasts, common, dataStoreManager,
                    reordered = { _reordered.tryEmit(it) },
                )
            val history = HistoryTools(analytics, songs, artists, albums, dataStoreManager)
            val view = ViewTools(catalog, handler, dataStoreManager, _views)
            (find.tools + listen.tools + sound.tools + view.tools + library.tools + history.tools).associateBy { it.tool.name }
        }

    override val tools: Flow<List<AiTool>> =
        settings.map { now -> entries.values.map { it.tool }.filter { now.allows(it.access) } }

    override suspend fun update(settings: AiToolsSettings) {
        store.edit { stored ->
            stored[ENABLED] = settings.enabled
            stored[LIBRARY] = settings.library
            stored[HISTORY] = settings.history
            stored[OTHER_DEVICES] = settings.otherDevices
        }
    }

    override suspend fun call(
        name: String,
        arguments: JsonObject,
        caller: String,
        stillOpen: () -> Boolean,
        granted: Set<AiToolAccess>,
    ): AiToolAnswer {
        val entry = entries[name] ?: return AiToolAnswer("SimpMusic has no tool of that name", isError = true)
        val label = caller.filterNot { it.isISOControl() }.trim().take(LONGEST_NAME).ifEmpty { "An AI app" }
        val start = TimeSource.Monotonic.markNow()
        var end = "done"
        return try {
            val call = ToolCall(ToolArguments(arguments), label, entry.tool.access, settings, stillOpen, told = { _uses.tryEmit(it) }, granted)
            val answer =
                try {
                    call.check()
                    entry.tool.refuseUnknown(arguments)
                    AiToolAnswer(entry.run(call).toString())
                } catch (failure: ToolFailure) {
                    end = "refused"
                    AiToolAnswer(failure.message.orEmpty(), isError = true)
                }
            // What went wrong can name what was found, so it is held to the same.
            call.check()
            if (!answer.isError) _uses.tryEmit(AiToolUse(label, change = null))
            answer
        } catch (failure: ToolFailure) {
            end = "refused"
            AiToolAnswer(failure.message.orEmpty(), isError = true)
        } catch (cancelled: CancellationException) {
            end = "cancelled"
            currentCoroutineContext().ensureActive()
            AiToolAnswer(FAILED, isError = true)
        } catch (error: Exception) {
            end = "failed (${error::class.simpleName})"
            AiToolAnswer(FAILED, isError = true)
        } finally {
            Logger.i(TAG, "$name for $label: $end, ${start.elapsedNow().inWholeMilliseconds} ms")
        }
    }

    private fun AiTool.refuseUnknown(arguments: JsonObject) {
        val known = (input["properties"] as? JsonObject)?.keys.orEmpty()
        val unknown = arguments.keys.firstOrNull { it !in known } ?: return
        fail("${unknown.take(LONGEST_NAME)} is no argument of $name, which takes ${known.joinToString()}")
    }

    private companion object {
        const val FAILED = "SimpMusic could not do that"
    }
}
