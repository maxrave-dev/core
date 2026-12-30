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
import androidx.datastore.preferences.core.stringPreferencesKey
import com.maxrave.data.library.LibraryEdits
import com.maxrave.data.lyrics.SourceLyrics
import com.maxrave.data.mediaservice.OutputChoice
import com.maxrave.data.mediaservice.QueueStarter
import com.maxrave.data.search.SongFinder
import com.maxrave.domain.data.model.aitools.AiAllowance
import com.maxrave.domain.data.model.aitools.AiCaller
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
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.serialization.json.JsonObject

private const val TAG = "AiTools"
private const val LONGEST_NAME = 40

private val ENABLED = booleanPreferencesKey("enabled")
private val TICKED = stringPreferencesKey("ticked")
private val AGENT_ENABLED = booleanPreferencesKey("agent_enabled")
private val OTHER_DEVICES = booleanPreferencesKey("other_devices")

/** The two switches there were before each thing had its own tick. */
private val LIBRARY = booleanPreferencesKey("library")
private val HISTORY = booleanPreferencesKey("history")

/** What was allowed by them stays allowed. */
private fun Preferences.tickedBefore(): Set<AiToolAccess> =
    buildSet {
        addAll(listOf(AiToolAccess.PLAY, AiToolAccess.QUEUE, AiToolAccess.SOUND, AiToolAccess.OUTPUTS, AiToolAccess.VIEW))
        if (this@tickedBefore[LIBRARY] == true) addAll(listOf(AiToolAccess.LIBRARY, AiToolAccess.SAVE, AiToolAccess.PLAYLISTS))
        if (this@tickedBefore[HISTORY] == true) add(AiToolAccess.HISTORY)
    }

private fun String.toTicked(): Set<AiToolAccess> = split(',').mapNotNullTo(mutableSetOf()) { name -> AiToolAccess.entries.find { it.name == name } }

private fun Set<AiToolAccess>.toStored(): String = joinToString(",") { it.name }

internal class AiToolsRepositoryImpl(
    /** This install's own, in no backup: a restored one changes nothing about what is allowed here. */
    private val store: DataStore<Preferences>,
    private val previews: AiPreviewsImpl,
    handler: MediaPlayerHandler,
    queueStarter: QueueStarter,
    libraryEdits: LibraryEdits,
    sourceLyrics: SourceLyrics,
    private val dataStoreManager: DataStoreManager,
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
        store.data.map { it.toSettings() }.distinctUntilChanged()

    private fun Preferences.toSettings() =
        AiToolsSettings(
            isAgentOn = this[AGENT_ENABLED] == true,
            isOutsideOn = this[ENABLED] == true,
            ticked = this[TICKED]?.toTicked() ?: if (ENABLED in this) tickedBefore() else AiToolsSettings.AT_FIRST,
            otherDevices = this[OTHER_DEVICES] == true,
        )

    /** Kilo may keep what it is sent, so what was listened to never goes there, as with the taste card. */
    private fun allowance(caller: AiCaller): Flow<AiAllowance> =
        if (caller == AiCaller.OUTSIDE) {
            settings.map { it.of(caller) }
        } else {
            combine(settings, dataStoreManager.aiProvider) { now, provider ->
                val agent = now.of(caller)
                if (provider.equals(DataStoreManager.AI_PROVIDER_KILO, ignoreCase = true)) agent.copy(ticked = agent.ticked - AiToolAccess.HISTORY) else agent
            }
        }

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

    override fun tools(caller: AiCaller): Flow<List<AiTool>> =
        allowance(caller).map { now -> entries.values.map { it.tool }.filter { now.allows(it.access) } }

    override suspend fun update(change: (AiToolsSettings) -> AiToolsSettings) {
        store.edit { stored ->
            // Read in here: of two changes at once, neither may bring back what the other took away.
            val settings = change(stored.toSettings())
            stored[ENABLED] = settings.isOutsideOn
            stored[AGENT_ENABLED] = settings.isAgentOn
            stored[TICKED] = settings.ticked.toStored()
            stored[OTHER_DEVICES] = settings.otherDevices
        }
    }

    override suspend fun call(
        name: String,
        arguments: JsonObject,
        caller: String,
        from: AiCaller,
        stillOpen: () -> Boolean,
        granted: Set<AiToolAccess>,
        agreed: Boolean,
        extendsQueue: Boolean,
        onAdded: (done: Int, total: Int) -> Unit,
    ): AiToolAnswer {
        val entry = entries[name] ?: return AiToolAnswer("SimpMusic has no tool of that name", isError = true)
        val label = caller.filterNot { it.isISOControl() }.trim().take(LONGEST_NAME).ifEmpty { "An AI app" }
        val start = TimeSource.Monotonic.markNow()
        var end = "done"
        val call =
            ToolCall(
                ToolArguments(arguments), label, from, entry.tool.access, allowance(from), previews, stillOpen,
                told = { _uses.tryEmit(it) }, granted, agreed, extendsQueue, onAdded,
            )
        val given = try {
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
            if (!answer.isError) _uses.tryEmit(AiToolUse(from, label, change = null))
            if (answer.isError) answer else answer.copy(tellsHistory = call.tellsHistory)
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
        return given.copy(startedAs = call.startedAs)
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
