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

package com.maxrave.data.mediaservice

import com.maxrave.common.Config.ALBUM_CLICK
import com.maxrave.common.Config.PLAYLIST_CLICK
import com.maxrave.common.Config.RADIO_CLICK
import com.maxrave.common.Config.RECOVER_TRACK_QUEUE
import com.maxrave.common.Config.SHARE
import com.maxrave.common.Config.SONG_CLICK
import com.maxrave.common.Config.VIDEO_CLICK
import com.maxrave.common.LOCAL_PLAYLIST_ID
import com.maxrave.common.LOCAL_PLAYLIST_ID_SAVED_QUEUE
import com.maxrave.common.MERGING_DATA_TYPE
import com.maxrave.common.SPONSOR_BLOCK_MIN_SEGMENT_SECONDS
import com.maxrave.common.SPONSOR_BLOCK_SKIP_MARGIN_MS
import com.maxrave.common.SponsorBlockType
import com.maxrave.data.mediaservice.mac.MacOSMediaIntegration
import com.maxrave.data.mediaservice.mac.MacOSRemoteCommandListener
import com.maxrave.data.mediaservice.mac.NowPlayingInfo
import com.maxrave.data.scrobble.Scrobbler
import com.maxrave.domain.data.entities.NewFormatEntity
import com.maxrave.domain.data.entities.SongEntity
import com.maxrave.domain.data.model.browse.album.Track
import com.maxrave.domain.data.model.mediaService.QueueSource
import com.maxrave.domain.data.model.mediaService.QueueSource.CONTEXT
import com.maxrave.domain.data.model.mediaService.QueueSource.QUEUED
import com.maxrave.domain.data.model.mediaService.QueueSource.RECOMMENDED
import com.maxrave.domain.data.model.mediaService.SponsorSkipSegments
import com.maxrave.domain.data.model.streams.YouTubeWatchEndpoint
import com.maxrave.domain.data.player.AppOnScreen
import com.maxrave.domain.data.player.DelayEffect
import com.maxrave.domain.data.player.EightDDirection
import com.maxrave.domain.data.player.EightDEffect
import com.maxrave.domain.data.player.GenericCastState
import com.maxrave.domain.data.player.GenericCommandButton
import com.maxrave.domain.data.player.GenericMediaItem
import com.maxrave.domain.data.player.GenericPlaybackParameters
import com.maxrave.domain.data.player.GenericTracks
import com.maxrave.domain.data.player.PlayerConstants
import com.maxrave.domain.data.player.PlayerError
import com.maxrave.domain.data.player.ReverbEffect
import com.maxrave.domain.data.player.ReverbPreset
import com.maxrave.domain.extension.isVideo
import com.maxrave.domain.extension.now
import com.maxrave.domain.extension.toGenericMediaItem
import com.maxrave.domain.extension.toSongEntity
import com.maxrave.domain.manager.DataStoreManager
import com.maxrave.domain.manager.DataStoreManager.Values.FALSE
import com.maxrave.domain.manager.DataStoreManager.Values.TRUE
import com.maxrave.domain.mediaservice.handler.ControlState
import com.maxrave.domain.mediaservice.handler.EndlessExtension
import com.maxrave.domain.mediaservice.handler.MediaPlayerHandler
import com.maxrave.domain.mediaservice.handler.NowPlayingTrackState
import com.maxrave.domain.mediaservice.handler.PlayerEvent
import com.maxrave.domain.mediaservice.handler.PlaylistType
import com.maxrave.domain.mediaservice.handler.QueueData
import com.maxrave.domain.mediaservice.handler.RadioQueueTrim
import com.maxrave.domain.mediaservice.handler.RepeatState
import com.maxrave.domain.mediaservice.handler.SimpleMediaState
import com.maxrave.domain.mediaservice.handler.SleepTimerState
import com.maxrave.domain.mediaservice.handler.ToastType
import com.maxrave.domain.mediaservice.player.MediaPlayerInterface
import com.maxrave.domain.mediaservice.player.MediaPlayerListener
import com.maxrave.domain.repository.AnalyticsRepository
import com.maxrave.domain.repository.ArtworkRepository
import com.maxrave.domain.repository.DiscordRepository
import com.maxrave.domain.repository.EqualizerRepository
import com.maxrave.domain.repository.LocalPlaylistRepository
import com.maxrave.domain.repository.PlaybackPositionRepository
import com.maxrave.domain.repository.SongRepository
import com.maxrave.domain.repository.StreamRepository
import com.maxrave.domain.utils.MusicVideoType
import com.maxrave.domain.utils.REPLAY_MIX_PLAYLIST_ID
import com.maxrave.domain.utils.Resource
import com.maxrave.domain.utils.connectArtists
import com.maxrave.domain.utils.toArrayListTrack
import com.maxrave.domain.utils.toSongEntity
import com.maxrave.domain.utils.toTrack
import com.maxrave.logger.Logger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.cancellable
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.lastOrNull
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.singleOrNull
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import org.koin.mp.KoinPlatform.getKoin
import org.simpmusic.nowplayingcenter.NPYC
import org.simpmusic.nowplayingcenter.domain.NowPlayingListener
import org.simpmusic.nowplayingcenter.domain.Platform
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.pow
import kotlin.time.Duration.Companion.milliseconds
import com.maxrave.ktorext.network.AppNetwork
import com.maxrave.domain.data.entities.DownloadState

private val TAG = "JvmMediaPlayerHandler"

// Ceiling on how far the published position may run ahead of the last real reading from mpv.
// Sized just above the largest staircase step measured on this machine (~520 ms), so an ordinary
// gap is bridged while a genuine stall stops the number rather than letting it drift.
private const val SMOOTH_MAX_LEAD_MS = 600L

// A jump wider than this is a seek or a track change, not the staircase — take the real value
// immediately instead of easing towards it.
private const val SMOOTH_SNAP_MS = 1_000L

// Position tick while no window is on screen (AppOnScreen). Nothing draws the position then, and a
// minimized window still renders on Windows and Linux, so 50 ms ticks were 20 frames a second of
// it. A second still serves what reads the ticks off screen: SponsorBlock (a skip can now land up to
// a second late), the watch-time pings, the 5 s position save and the scrobbler.
private const val OFF_SCREEN_TICK_MS = 1_000L

// How often "Pause when muted" asks whether the computer's own output is muted. Window hidden or not:
// the mute keys work either way.
private const val SYSTEM_VOLUME_POLL_MS = 1_000L

class JvmMediaPlayerHandlerImpl(
    private val dataStoreManager: DataStoreManager,
    private val songRepository: SongRepository,
    private val streamRepository: StreamRepository,
    private val localPlaylistRepository: LocalPlaylistRepository,
    private val analyticsRepository: AnalyticsRepository,
    private val discordRepository: DiscordRepository,
    playbackPositionRepository: PlaybackPositionRepository,
    private val equalizerRepository: EqualizerRepository,
    private val coroutineScope: CoroutineScope,
) : MediaPlayerHandler,
    MediaPlayerListener {
    private val backgroundScope = CoroutineScope(Dispatchers.IO + SupervisorJob())

    // Smoothing state for the position this handler PUBLISHES. Measured on 2026-09-12: mpv moves
    // `time-pos` only three to four times a second, in steps of 250-500 ms, so the raw number is a
    // staircase and every progress bar and clock in the app inherits it. Upstream cannot do better
    // — mpv#13695 asks for a finer property and is still open, and mpv#4195 shows property
    // observation is coarser still — so the client has to fill the gaps in itself, which is exactly
    // what mpv#15253 tells client authors to do.
    //
    // Only what is PUBLISHED is smoothed. Everything that reads the player to decide something —
    // the crossfade trigger, the sleep timer, the position persist, the scrobbler — still sees
    // mpv's own number.
    private var smoothAnchorMs = -1L
    private var smoothAnchorAtNanos = 0L
    private var smoothLastPublishedMs = -1L

    /**
     * Drops the smoothing so the very next tick publishes mpv's own number.
     *
     * Called wherever the position is MOVED rather than allowed to advance. The numeric guard in
     * [smoothedPosition] cannot stand in for this: the most the published value can ever run ahead
     * is [SMOOTH_MAX_LEAD_MS], so a backwards seek shorter than that is arithmetically
     * indistinguishable from having simply extrapolated too far — and treated as the latter, the
     * bar would sit still instead of following the drag.
     */
    private fun resetPositionSmoothing() {
        smoothAnchorMs = -1L
        smoothLastPublishedMs = -1L
    }

    private fun smoothedPosition(rawMs: Long): Long {
        val playing = _controlState.value.isPlaying
        val nowNanos = System.nanoTime()
        val resync =
            !playing ||
                smoothAnchorMs < 0L ||
                rawMs < 0L ||
                kotlin.math.abs(rawMs - smoothLastPublishedMs) > SMOOTH_SNAP_MS
        if (resync) {
            smoothAnchorMs = rawMs
            smoothAnchorAtNanos = nowNanos
            smoothLastPublishedMs = rawMs
            return rawMs
        }
        if (rawMs != smoothAnchorMs) {
            smoothAnchorMs = rawMs
            smoothAnchorAtNanos = nowNanos
        }
        val speed = player.playbackParameters.speed.takeIf { it > 0f } ?: 1f
        val elapsedMs = ((nowNanos - smoothAnchorAtNanos) / 1_000_000L * speed).toLong()
        val predictedMs = smoothAnchorMs + elapsedMs.coerceAtMost(SMOOTH_MAX_LEAD_MS)
        val publishedMs = maxOf(smoothLastPublishedMs, predictedMs)
        smoothLastPublishedMs = publishedMs
        return publishedMs
    }

    // Linux (MPRIS) and Windows (SMTC) both go through NPYC/JMTC; macOS uses the
    // dedicated MacOSMediaIntegration below. runCatching keeps a failed native
    // init from taking down the whole handler — every nypc call site is already
    // null-safe, so a null here simply disables system media controls.
    private val nypc =
        if (getPlatform() is Platform.Linux || getPlatform() is Platform.Windows) {
            runCatching { NPYC(getPlatform()) }.getOrNull()
        } else {
            null
        }

    // macOS Media Integration (Now Playing Center + Remote Command Center)
    private val macOSMediaIntegration: MacOSMediaIntegration? by lazy {
        if (MacOSMediaIntegration.isSupported()) {
            MacOSMediaIntegration.getInstance()
        } else {
            null
        }
    }

    private fun getPlatform(): Platform {
        val os = System.getProperty("os.name").lowercase()
        return if (os.contains("win")) {
            Platform.Windows
        } else if (os.contains("mac")) {
            Platform.MacOs
        } else {
            Platform.Linux(
                "SimpMusic",
                // MPRIS DesktopEntry: GNOME takes the media widget's icon from "<this>.desktop",
                // so it must name the file the AppImage's AppRun installs (desktopApp/build.gradle.kts).
                "com-maxrave-simpmusic-MainKt",
            )
        }
    }

    override val player: MediaPlayerInterface = getKoin().get()

    private val artwork: ArtworkRepository = getKoin().get()

    @Volatile
    private var discordRPC: RichPresenceClient? = null

    /**
     * Built here rather than injected: it needs nothing this handler does not already hold, and
     * threading it through [createMediaServiceHandler] would mean changing that expect signature
     * and all three actuals for one dependency.
     */
    // Once a play counts as listened, the song's audio analysis goes to the lyrics server too.
    private val scrobbler = Scrobbler(dataStoreManager) { videoId -> songRepository.contributeAudioAnalysis(videoId) }
    override var onUpdateNotification: (List<GenericCommandButton>) -> Unit = {}
    override var showToast: (ToastType) -> Unit = {}
    override var pushPlayerError: (PlayerError) -> Unit = {}
    private val _simpleMediaState = MutableStateFlow<SimpleMediaState>(SimpleMediaState.Initial)
    override val simpleMediaState: StateFlow<SimpleMediaState> = _simpleMediaState.asStateFlow()

    private val _nowPlaying = MutableStateFlow<GenericMediaItem?>(player.currentMediaItem)
    override val nowPlaying: StateFlow<GenericMediaItem?> = _nowPlaying.asStateFlow()

    private val _queueData =
        MutableStateFlow<QueueData>(
            QueueData(
                queueState = QueueData.StateSource.STATE_CREATED,
                data = QueueData.Data(),
            ),
        )
    override val queueData = _queueData.asStateFlow()
    private val queue = QueueEditor(player, coroutineScope, _queueData, songRepository) {
        updateNextPreviousTrackAvailability()
        loadMoreNearTheEnd()
    }
    private var loadSource: List<Track> = emptyList()
    private var continuationSource = CONTEXT

    private val _controlState =
        MutableStateFlow<ControlState>(
            ControlState(
                isPlaying = player.isPlaying,
                isShuffle = player.shuffleModeEnabled,
                repeatState =
                    when (player.repeatMode) {
                        PlayerConstants.REPEAT_MODE_ONE -> {
                            RepeatState.One
                        }

                        PlayerConstants.REPEAT_MODE_ALL -> {
                            RepeatState.All
                        }

                        PlayerConstants.REPEAT_MODE_OFF -> {
                            RepeatState.None
                        }

                        else -> {
                            RepeatState.None
                        }
                    },
                isLiked = false,
                isNextAvailable = player.hasNextMediaItem(),
                isPreviousAvailable = player.hasPreviousMediaItem(),
                isCrossfading = false,
                volume = player.volume,
            ),
        )

    override val controlState: StateFlow<ControlState> = _controlState.asStateFlow()

    private val _nowPlayingState = MutableStateFlow<NowPlayingTrackState>(NowPlayingTrackState.initial())
    override val nowPlayingState: StateFlow<NowPlayingTrackState> = _nowPlayingState.asStateFlow()

    private val sleepTimer =
        SleepTimer(player, coroutineScope) {
            val data = queueData.value.data
            val index = currentOrderIndex()
            // A queue still waiting for its next page has tracks to come, whatever its list ends with now.
            data.continuation.isNullOrEmpty() && index >= 0 && index == data.listTracks.lastIndex
        }
    override val sleepTimerState: StateFlow<SleepTimerState> = sleepTimer.state

    private val dislikedSongs = DislikedSongs(player)
    private val pauseWhenMuted = PauseWhenMuted(player)

    /** The computer's own output as last read for "Pause when muted"; the app's volume is the other half. */
    @Volatile
    private var systemOutputMuted = false
    private val longTrackResume = LongTrackResume(player, playbackPositionRepository)
    private val heardTrack = HeardTrack(player)

    // SponsorBlock skip segments
    private val _skipSegments: MutableStateFlow<List<SponsorSkipSegments>?> = MutableStateFlow<List<SponsorSkipSegments>?>(null)
    override val skipSegments: StateFlow<List<SponsorSkipSegments>?> = _skipSegments.asStateFlow()

    // SponsorBlock's ticked categories, kept current by a collector in init; null while SponsorBlock is
    // off or not loaded yet. The per-tick skip check reads this instead of asking DataStore on every 50 ms tick: those
    // reads (one for the switch plus one per category) kept landing in the middle of the 5 s position
    // save on Windows (see ReadsWaitForWritesStorage).
    private val sponsorBlockCategories = MutableStateFlow<Set<String>?>(null)

    private val _format: MutableStateFlow<NewFormatEntity?> = MutableStateFlow<NewFormatEntity?>(null)
    override val format: StateFlow<NewFormatEntity?> = _format.asStateFlow()

    private val _currentSongIndex: MutableStateFlow<Int> = MutableStateFlow(player.currentMediaItemIndex)
    override val currentSongIndex: StateFlow<Int> = _currentSongIndex.asStateFlow()

    // Desktop never casts; expose a fixed not-casting state to satisfy the interface.
    // Set while the queue plays on a LAN receiver (MpvPlayerAdapter reports it).
    private val _castState = MutableStateFlow(GenericCastState.NOT_CASTING)
    override val castState: StateFlow<GenericCastState> = _castState.asStateFlow()

    override fun onCastStateChanged(castState: GenericCastState) {
        _castState.value = castState
    }

    // List of Specific variables

    private var skipSilent = false

    private var normalizeVolume = false

    private var watchTimeList: ArrayList<Float> = arrayListOf()

    private var volumeNormalizationJob: Job? = null

    private var getSkipSegmentsJob: Job? = null

    private var getFormatJob: Job? = null

    private var progressJob: Job? = null

    private var bufferedJob: Job? = null

    private var updateNotificationJob: Job? = null

    private var toggleLikeJob: Job? = null

    private var loadJob: Job? = null
    private var restoreJob: Job? = null
    private val restoreQueueMutex = Mutex()

    private var songEntityJob: Job? = null

    private var jobWatchtime: Job? = null

    private var getDataOfNowPlayingTrackStateJob: Job? = null

    // Discord Rich Presence is pushed event-driven (song change, resume, seek, speed) instead of on
    // the 100ms progress tick: the gateway only tolerates a few presence updates per minute, so the
    // old 10Hz spam kept disconnecting the socket and froze presence on the previous song (#2236).
    // Ordering uses a monotonic sequence (rpcEventSeq), NOT wall-clock time, since the wall clock can
    // step backward (NTP/manual) and would otherwise freeze presence. Snapshots are written with a
    // compare-and-keep-newest update (never overwriting a newer `seq` with an older one, regardless of
    // suspend-resume interleaving) and conflated through a single sender (rpcSenderJob), which drops
    // any snapshot older than the last one it handled and drops snapshots while playback isn't active
    // (per controlState.isPlaying) so a stale in-flight send can't resurrect presence after pause/close.
    private val rpcEventSeq = AtomicLong(0L)

    private data class RpcSnapshot(
        val song: SongEntity,
        val progressMs: Long,
        val durationMs: Long,
        val speed: Float,
        val seq: Long,
    )

    private val rpcSnapshotFlow = MutableStateFlow<RpcSnapshot?>(null)

    @Volatile
    private var rpcSenderJob: Job? = null

    private val json =
        Json {
            ignoreUnknownKeys = true
            encodeDefaults = true
            explicitNulls = false
        }

    private fun fromListIntToString(list: List<Int>?): String? = list?.let { json.encodeToString(list) }

    private fun fromStringToListInt(value: String?): List<Int>? =
        try {
            value?.let { json.decodeFromString<List<Int>>(it) }
        } catch (e: Exception) {
            e.printStackTrace()
            null
        }

    //
    init {
        player.addListener(this)
        observeOfflineOnly()
        coroutineScope.launch {
            dataStoreManager.endlessQueue.distinctUntilChanged().drop(1).collect { syncRecommended() }
        }
        progressJob = Job()
        bufferedJob = Job()
        volumeNormalizationJob = Job()
        updateNotificationJob = Job()
        toggleLikeJob = Job()
        loadJob = Job()
        songEntityJob = Job()
        getSkipSegmentsJob = Job()
        getFormatJob = Job()
        jobWatchtime = Job()
        skipSilent = runBlocking { dataStoreManager.skipSilent.first() == TRUE }
        // Collected rather than read once like the settings around it: the equalizer is adjusted
        // while music is playing, and a curve that only takes effect after a restart is useless
        // for judging what you just changed.
        backgroundScope.launch {
            combine(
                dataStoreManager.equalizerEnabled,
                equalizerRepository.settings,
            ) { enabled, equalizer ->
                // Switched off sends a flat curve rather than skipping the call: the filter
                // chain has to actually come out of mpv, and the stored bands are left alone
                // so switching back on returns to the user's own shape.
                if (enabled == TRUE) equalizer.bandsDb to equalizer.preampDb else emptyList<Float>() to 0f
            }.distinctUntilChanged().collect { (bands, preamp) -> player.setEqualizer(bandsDb = bands, preampDb = preamp) }
        }
        // A collector of its own rather than more legs on the equalizer's: `combine` takes at most
        // five flows with a lambda, and these seven fold into two halves that each stand alone.
        backgroundScope.launch {
            val delayEffects =
                combine(
                    dataStoreManager.delayEnabled,
                    dataStoreManager.delayTimeMs,
                    dataStoreManager.delayFeedback,
                    dataStoreManager.delayMix,
                ) { enabled, timeMs, feedback, mix ->
                    // Off is null rather than a zero mix: the filter has to actually come out of
                    // mpv's chain, and the stored values are left alone so switching back on
                    // returns to the user's own settings.
                    if (enabled == TRUE) DelayEffect(timeMs = timeMs, feedback = feedback, mix = mix) else null
                }
            val reverbEffects =
                combine(
                    dataStoreManager.reverbEnabled,
                    dataStoreManager.reverbPreset,
                    dataStoreManager.reverbMix,
                ) { enabled, presetName, mix ->
                    if (enabled == TRUE) {
                        ReverbEffect(
                            // A room written by a newer build is a name this one has never heard
                            // of; falling back beats letting valueOf take the whole collector down.
                            preset = runCatching { ReverbPreset.valueOf(presetName) }.getOrDefault(ReverbPreset.HALL),
                            mix = mix,
                        )
                    } else {
                        null
                    }
                }
            combine(delayEffects, reverbEffects, dataStoreManager.toneEffects()) { echo, room, tone -> tone.copy(delay = echo, reverb = room) }
                .distinctUntilChanged()
                .collect { effects -> player.setAudioEffects(effects) }
        }
        backgroundScope.launch {
            combine(
                dataStoreManager.eightDEnabled,
                dataStoreManager.eightDDirection,
                dataStoreManager.eightDPeriodSeconds,
            ) { enabled, direction, seconds ->
                if (enabled == TRUE) {
                    EightDEffect(EightDDirection.fromStored(direction), seconds).normalized()
                } else {
                    null
                }
            }.distinctUntilChanged().collect { player.setEightD(it) }
        }
        backgroundScope.launch { dataStoreManager.skipDislikedSongs.collect { dislikedSongs.enabled = it } }
        backgroundScope.launch { dataStoreManager.resumeLongTracks.collect { longTrackResume.enabled = it } }
        coroutineScope.launch {
            // Nothing reports the computer's volume changing, so it is asked every second while the setting is on.
            dataStoreManager.pauseWhenMuted.collectLatest { enabled ->
                pauseWhenMuted.enabled = enabled
                systemOutputMuted = false
                if (!enabled) {
                    pauseWhenMuted.onVolume(muted = player.volume <= 0f)
                    return@collectLatest
                }
                while (true) {
                    systemOutputMuted = player.readSystemOutputMuted() == true
                    pauseWhenMuted.onVolume(muted = player.volume <= 0f || systemOutputMuted)
                    delay(SYSTEM_VOLUME_POLL_MS)
                }
            }
        }
        normalizeVolume =
            runBlocking { dataStoreManager.normalizeVolume.first() == TRUE }
        _nowPlaying.value = player.currentMediaItem
        if (runBlocking { dataStoreManager.saveStateOfPlayback.first() } == TRUE) {
            Logger.d(TAG, "SaveStateOfPlayback TRUE")
            val shuffleKey = runBlocking { dataStoreManager.shuffleKey.first() }
            val repeatKey = runBlocking { dataStoreManager.repeatKey.first() }
            Logger.d(TAG, "Shuffle: $shuffleKey")
            Logger.d(TAG, "Repeat: $repeatKey")
            val restoredShuffle = shuffleKey == TRUE
            val restoredRepeatMode =
                when (repeatKey) {
                    DataStoreManager.REPEAT_ONE -> PlayerConstants.REPEAT_MODE_ONE
                    DataStoreManager.REPEAT_ALL -> PlayerConstants.REPEAT_MODE_ALL
                    else -> PlayerConstants.REPEAT_MODE_OFF
                }
            player.shuffleModeEnabled = restoredShuffle
            player.repeatMode = restoredRepeatMode
            // Ensure controlState is in sync after restore, regardless of listener callbacks
            _controlState.value =
                _controlState.value.copy(
                    isShuffle = restoredShuffle,
                    repeatState =
                        when (restoredRepeatMode) {
                            PlayerConstants.REPEAT_MODE_ONE -> RepeatState.One
                            PlayerConstants.REPEAT_MODE_ALL -> RepeatState.All
                            else -> RepeatState.None
                        },
                )
        }
        player.volume = runBlocking { dataStoreManager.playerVolume.first() }
        mayBeRestoreQueue()
        nypc?.setListener(
            object : NowPlayingListener {
                override fun onPlayPause() {
                    coroutineScope.launch {
                        onPlayerEvent(PlayerEvent.PlayPause)
                    }
                }

                override fun onNext() {
                    coroutineScope.launch {
                        onPlayerEvent(PlayerEvent.Next)
                    }
                }

                override fun onPrevious() {
                    coroutineScope.launch {
                        onPlayerEvent(PlayerEvent.Previous)
                    }
                }

                override fun onStop() {
                    coroutineScope.launch {
                        onPlayerEvent(PlayerEvent.Stop)
                    }
                }
            },
        )
        // Initialize macOS media integration
        initializeMacOSMediaIntegration()
        coroutineScope.launch {
            val controlStateJob =
                launch {
                    controlState.collectLatest {
                        updateNotification()
                    }
                }
            val sponsorBlockCategoriesJob =
                launch {
                    combine(
                        SponsorBlockType.toList().map { type ->
                            dataStoreManager.getString(type.value).map { if (it == TRUE) type.value else null }
                        },
                    ) { ticked -> ticked.filterNotNull().toSet() }
                        .combine(dataStoreManager.sponsorBlockEnabled) { ticked, enabled -> ticked.takeIf { enabled == TRUE } }
                        .collect { sponsorBlockCategories.value = it }
                }
            val skipSegmentsJob =
                launch {
                    simpleMediaState
                        .filter { it is SimpleMediaState.Progress }
                        .map {
                            val current = (it as SimpleMediaState.Progress).progress
                            val duration = player.duration
                            if (duration > 0L) {
                                (current.toFloat() / player.duration) * 100
                            } else {
                                -1f
                            }
                        }.filter { it >= 0f }
                        .distinctUntilChanged()
                        .collect { current ->
                            val categories = sponsorBlockCategories.value
                            val skipSegments = skipSegments.value
                            if (categories != null && player.duration > 0L && skipSegments != null) {
                                for (skip in skipSegments) {
                                    if (categories.contains(skip.category)) {
                                        if (skip.segment[1] - skip.segment[0] < SPONSOR_BLOCK_MIN_SEGMENT_SECONDS) {
                                            continue
                                        }
                                        val firstPart = ((skip.segment[0] / skip.videoDuration) * 100).toFloat()
                                        val secondPart =
                                            ((skip.segment[1] / skip.videoDuration) * 100).toFloat()
                                        if (current in firstPart..secondPart) {
                                            Logger.w(TAG, "Seek to $secondPart")
                                            Logger.d(TAG, "Seek to Cr: $current, First: $firstPart, Second: $secondPart")
                                            skipSegment(
                                                (secondPart * player.duration).toLong() / 100 + SPONSOR_BLOCK_SKIP_MARGIN_MS,
                                            )
                                            showToast(ToastType.SponsorBlockSkip(skip.category))
                                        }
                                    }
                                }
                            }
                        }
                }
            val playbackJob =
                launch {
                    format.collectLatest { formatTemp ->
                        if (dataStoreManager.sendBackToGoogle.first() == TRUE) {
                            if (formatTemp != null) {
                                println("format in viewModel: $formatTemp")
                                Logger.d(TAG, "Collect format ${formatTemp.videoId}")
                                Logger.w(TAG, "Format expire at ${formatTemp.expiredTime}")
                                Logger.i(TAG, "AtrUrl ${formatTemp.playbackTrackingAtrUrl}")
                                initPlayback(
                                    formatTemp.playbackTrackingVideostatsPlaybackUrl,
                                    formatTemp.playbackTrackingAtrUrl,
                                    formatTemp.playbackTrackingVideostatsWatchtimeUrl,
                                    formatTemp.cpn,
                                )
                            }
                        }
                    }
                }
            val playbackSpeedPitchJob =
                launch {
                    combine(dataStoreManager.playbackSpeed, dataStoreManager.pitch) { speed, pitch ->
                        Pair(speed, pitch)
                    }.distinctUntilChanged().collectLatest { pair ->
                        Logger.w(TAG, "Playback speed: ${pair.first}, Pitch: ${pair.second}")
                        player.playbackParameters =
                            GenericPlaybackParameters(
                                pair.first,
                                2f.pow(pair.second.toFloat() / 12),
                            )
                        Logger.w(TAG, "Playback current speed: ${player.playbackParameters.speed}, Pitch: ${player.playbackParameters.pitch}")
                        // A speed change shifts the RPC start/end timestamps (Discord renders the bar
                        // from timestamps client-side), so refresh presence while actively playing.
                        if (player.isPlaying) {
                            nowPlayingState.value.songEntity?.let { updateDiscordRpc(it) }
                        }
                    }
                }
            val discordRPCEnabledJob =
                launch {
                    // Run Rich Presence only when enabled AND logged in; a client built with a blank
                    // token loops reconnect forever (issue #2157). Combining both flows also tears
                    // the RPC down as soon as the user logs out.
                    combine(
                        dataStoreManager.richPresenceEnabled,
                        discordRepository.loggedIn,
                    ) { enabled, loggedIn ->
                        enabled == TRUE && loggedIn
                    }.distinctUntilChanged()
                        .collectLatest { shouldRun ->
                            if (shouldRun) {
                                // Both branches below are independently idempotent: a toggle
                                // on→off→on race must not skip (re)creating whichever of
                                // discordRPC/rpcSenderJob dropped out (#Fix 6).
                                if (discordRPC == null) {
                                    discordRPC = createRichPresenceClient(discordRepository)
                                }
                                if (rpcSenderJob?.isActive != true) {
                                    // One sender for the whole RPC lifetime: collectLatest cancels an
                                    // in-flight send (socket spin-wait or artwork HTTP) the moment a
                                    // newer snapshot arrives, giving both ordering and latest-wins.
                                    rpcSenderJob =
                                        coroutineScope.launch(Dispatchers.IO) {
                                            var lastHandledSeq = 0L
                                            rpcSnapshotFlow.filterNotNull().collectLatest { snap ->
                                                if (snap.seq < lastHandledSeq) return@collectLatest
                                                lastHandledSeq = snap.seq
                                                // Drop it if playback stopped meanwhile — e.g. a
                                                // seek's updateDiscordRpc() suspends at
                                                // playbackSpeed.first() and its snapshot lands here
                                                // after onIsPlayingChanged(false) already closed the
                                                // RPC (Fix 1). controlState.value is a safe field
                                                // read from Dispatchers.IO, unlike player.isPlaying.
                                                if (!controlState.value.isPlaying) return@collectLatest
                                                discordRPC
                                                    ?.updateSong(snap.progressMs, snap.durationMs, snap.speed, snap.song)
                                                    ?.onFailure {
                                                        if (it !is CancellationException) {
                                                            Logger.e(
                                                                TAG,
                                                                "Discord RPC update failed: ${it.message}",
                                                            )
                                                        }
                                                    }
                                            }
                                        }
                                    nowPlayingState.value.songEntity?.let { song ->
                                        updateDiscordRpc(song)
                                    }
                                }
                            } else {
                                // NonCancellable: this cleanup must run to completion even if a newer
                                // upstream emission cancels this collectLatest action mid-flight,
                                // otherwise the next `shouldRun` pass could see a half-torn-down state
                                // (Fix 6).
                                withContext(NonCancellable) {
                                    rpcSenderJob?.cancel()
                                    rpcSenderJob = null
                                    if (discordRPC?.isRpcRunning() == true) {
                                        discordRPC?.closeRPC()
                                    }
                                    discordRPC = null
                                    // Drop any retained snapshot so a relaunched sender (fresh
                                    // lastHandledSeq = 0) can't replay a stale update to the freshly
                                    // created socket on an off→on toggle (Fix B). rpcEventSeq itself is
                                    // NOT reset — it must stay monotonic across toggles.
                                    rpcSnapshotFlow.value = null
                                }
                            }
                        }
                }
            controlStateJob.join()
            sponsorBlockCategoriesJob.join()
            skipSegmentsJob.join()
            playbackJob.join()
            playbackSpeedPitchJob.join()
            discordRPCEnabledJob.join()
        }
    }

    private fun getDataOfNowPlayingState(mediaItem: GenericMediaItem) {
        val videoId =
            if (mediaItem.isVideo()) {
                mediaItem.mediaId.removePrefix(MERGING_DATA_TYPE.VIDEO)
            } else {
                mediaItem.mediaId
            }
        val track = mediaItem.track ?: queueData.value.data.listTracks.find { it.videoId == videoId }
        _nowPlayingState.update {
            it.copy(
                mediaItem = mediaItem,
                track = track,
            )
        }
        _format.value = null
        _skipSegments.value = null
        getDataOfNowPlayingTrackStateJob?.cancel()
        getDataOfNowPlayingTrackStateJob =
            coroutineScope.launch {
                Logger.w(TAG, "getDataOfNowPlayingState: $videoId")
                songRepository.getSongById(videoId).cancellable().singleOrNull().let { songEntity ->
                    // Both branches resolve to an entity that already carries the up-scaled
                    // thumbnail, so the now-playing state, Discord RPC and the OS media panels
                    // get the high-res URL immediately instead of waiting for the DB flow to
                    // re-emit. The regex matches any "=w<n>" / "-h<n>" size segment, not just
                    // w120, so 60/226/etc. are up-scaled too (parity with Android).
                    val song: SongEntity =
                        if (songEntity != null) {
                            _controlState.update { it.copy(isLiked = songEntity.liked) }
                            val thumbUrl =
                                Regex("=w\\d+-h\\d+").replace(
                                    track?.thumbnails?.lastOrNull()?.url
                                        ?: songEntity.thumbnails
                                        ?: "http://i.ytimg.com/vi/${songEntity.videoId}/maxresdefault.jpg",
                                    "=w544-h544",
                                )
                            if (songEntity.thumbnails != thumbUrl) {
                                songRepository.updateThumbnailsSongEntity(thumbUrl, songEntity.videoId).singleOrNull()?.let {
                                    Logger.d(TAG, "getDataOfNowPlayingState: Updated thumbs $it")
                                }
                            }
                            // Rows written before the parsers carried YouTube's real MUSIC_VIDEO_TYPE_*
                            // hold an invented label ("Song", "video", a view count). They are corrected
                            // here as the user plays them rather than by a migration. normalize() drops
                            // anything that is not a real type, so an unknown never overwrites a known one.
                            MusicVideoType.normalize(track?.videoType)?.let { freshVideoType ->
                                if (songEntity.videoType != freshVideoType) {
                                    songRepository.updateVideoTypeSongEntity(freshVideoType, songEntity.videoId).singleOrNull()?.let {
                                        Logger.d(TAG, "getDataOfNowPlayingState: Updated videoType $it")
                                    }
                                }
                            }
                            songRepository.updateSongInLibrary(now(), songEntity.videoId).singleOrNull().let {
                                Logger.d(TAG, "getDataOfNowPlayingState: $it")
                            }
                            // One about to be skipped is not a play, or it would climb into Most played.
                            if (!dislikedSongs.isUnwanted(songEntity)) songRepository.updateListenCount(songEntity.videoId)
                            songEntity.copy(thumbnails = thumbUrl)
                        } else {
                            _controlState.update { it.copy(isLiked = false) }
                            val thumbUrl =
                                Regex("=w\\d+-h\\d+").replace(
                                    track?.thumbnails?.lastOrNull()?.url
                                        ?: "http://i.ytimg.com/vi/${track?.videoId}/maxresdefault.jpg",
                                    "=w544-h544",
                                )
                            val newSong =
                                (track?.toSongEntity() ?: mediaItem.toSongEntity()).copy(
                                    thumbnails = thumbUrl,
                                )
                            songRepository
                                .insertSong(newSong)
                                .singleOrNull()
                                ?.let {
                                    Logger.d(TAG, "getDataOfNowPlayingState: $it")
                                }
                            newSong
                        }
                    _nowPlayingState.update {
                        it.copy(
                            songEntity = song,
                        )
                    }
                    // Genres for Analytics and the Info sheet, asked once per song (database 34).
                    songRepository.requestGenres(song.videoId, song.genres)
                    updateDiscordRpc(song)
                    // Launched separately: "now playing" is a network round trip, and this job
                    // still has the rest of the track state to publish.
                    coroutineScope.launch { scrobbler.onTrackStarted(song) }
                    nypc?.setNowPlaying(
                        song.title,
                        song.artistName?.joinToString(", ") ?: "",
                        song.albumName ?: "",
                        song.thumbnails,
                    )
                    updateMacOSNowPlayingInfo(song)
                }
                songEntityJob?.cancel()
                songEntityJob =
                    coroutineScope.launch {
                        songRepository.getSongAsFlow(videoId).cancellable().filterNotNull().collectLatest { songEntity ->
                            if (dataStoreManager.explicitContentEnabled.first() == FALSE && songEntity.isExplicit) {
                                showToast(ToastType.ExplicitContent)
                                if (player.hasNextMediaItem()) {
                                    player.seekToNext()
                                } else if (player.hasPreviousMediaItem()) {
                                    player.seekToPrevious()
                                } else {
                                    player.stop()
                                }
                                return@collectLatest
                            }
                            if (AppNetwork.current.offlineOnly && songEntity.downloadState != DownloadState.STATE_DOWNLOADED) {
                                passOverNotDownloaded(songEntity.videoId, mediaItem.rowId)
                                return@collectLatest
                            }
                            passedOver = null
                            passOverStreak = 0
                            if (dislikedSongs.shouldLeave(songEntity, queueData.value.data.listTracks.size)) {
                                leaveDislikedSong(songEntity)
                                return@collectLatest
                            }
                            _nowPlayingState.update {
                                it.copy(
                                    songEntity = songEntity,
                                )
                            }
                            _controlState.update {
                                it.copy(
                                    isLiked = songEntity.liked,
                                )
                            }
                        }
                    }
                if (dataStoreManager.sponsorBlockEnabled.first() == TRUE) {
                    getSkipSegments(videoId)
                }
                if (dataStoreManager.sendBackToGoogle.first() == TRUE) {
                    getFormat(videoId)
                }
            }
    }

    private fun getSkipSegments(videoId: String) {
        _skipSegments.value = null
        coroutineScope.launch {
            streamRepository.getSkipSegments(videoId).collect { response ->
                when (response) {
                    is Resource.Success -> {
                        _skipSegments.value = response.data
                    }

                    is Resource.Error -> {
                        Logger.e(TAG, "getSkipSegments: ${response.message}")
                        _skipSegments.value = null
                    }
                }
            }
        }
    }

    private fun getFormat(mediaId: String?) {
        getFormatJob?.cancel()
        getFormatJob =
            coroutineScope.launch {
                if (mediaId != null) {
                    streamRepository.getFormatFlow(mediaId).cancellable().collectLatest { f ->
                        Logger.d(TAG, "Get format for $mediaId: itag ${f?.itag}, expires ${f?.expiredTime}")
                        if (f != null) {
                            _format.emit(f)
                        } else {
                            _format.emit(null)
                        }
                    }
                }
            }
    }

    /** The queue id the watch-time reports carry: none for the local Replay Mix, a made-up id. */
    private val reportedPlaylistId: String?
        get() = queueData.value.data.playlistId?.takeUnless { it == REPLAY_MIX_PLAYLIST_ID }

    private fun initPlayback(
        playback: String?,
        atr: String?,
        watchTime: String?,
        cpn: String?,
    ) {
        jobWatchtime?.cancel()
        coroutineScope.launch {
            if (playback != null && atr != null && watchTime != null && cpn != null) {
                watchTimeList = arrayListOf()
                streamRepository
                    .initPlayback(playback, atr, watchTime, cpn, reportedPlaylistId)
                    .collect {
                        if (it.first == 204) {
                            Logger.d("Check initPlayback", "Success")
                            watchTimeList.add(0f)
                            watchTimeList.add(5.54f)
                            watchTimeList.add(it.second)
                            updateWatchTime()
                        }
                    }
            }
        }
    }

    private fun updateWatchTime() {
        coroutineScope.launch {
            jobWatchtime =
                launch {
                    simpleMediaState.collect { state ->
                        if (state is SimpleMediaState.Progress) {
                            val value = state.progress
                            if (value > 0 && watchTimeList.isNotEmpty()) {
                                val second = (value / 1000).toFloat()
                                if (second in watchTimeList.last()..watchTimeList.last() + 1.2f) {
                                    val watchTimeUrl =
                                        _format.value?.playbackTrackingVideostatsWatchtimeUrl
                                    val cpn = _format.value?.cpn
                                    if (second + 20.23f < (player.duration / 1000).toFloat()) {
                                        watchTimeList.add(second + 20.23f)
                                        if (watchTimeUrl != null && cpn != null) {
                                            streamRepository
                                                .updateWatchTime(
                                                    watchTimeUrl,
                                                    watchTimeList,
                                                    cpn,
                                                    reportedPlaylistId,
                                                ).collect { response ->
                                                    if (response == 204) {
                                                        Logger.d("Check updateWatchTime", "Success")
                                                    }
                                                }
                                        }
                                    } else {
                                        watchTimeList.clear()
                                        if (watchTimeUrl != null && cpn != null) {
                                            streamRepository
                                                .updateWatchTimeFull(
                                                    watchTimeUrl,
                                                    cpn,
                                                    reportedPlaylistId,
                                                ).collect { response ->
                                                    if (response == 204) {
                                                        Logger.d("Check updateWatchTimeFull", "Success")
                                                    }
                                                }
                                        }
                                    }
                                    Logger.w("Check updateWatchTime", watchTimeList.toString())
                                }
                            }
                        }
                    }
                }
            jobWatchtime?.join()
        }
    }

    private fun updateNextPreviousTrackAvailability() {
        _controlState.value =
            _controlState.value.copy(
                isNextAvailable = player.hasNextMediaItem(),
                // On the first track of the queue Previous restarts it, so the button stays usable there,
                // except under Repeat All in a radio or a mix, where it would wrap round to the end of a
                // queue that keeps loading more.
                isPreviousAvailable =
                    (player.hasPreviousMediaItem() || currentOrderIndex() == 0) &&
                        !(
                            player.repeatMode == PlayerConstants.REPEAT_MODE_ALL &&
                                currentOrderIndex() == 0 &&
                                queueData.value.data.neverEnds
                        ),
            )
        coroutineScope.launch {
            nypc?.setButtonEnabled(
                isPlaying = controlState.value.isPlaying,
                canGoNext = controlState.value.isNextAvailable,
                canGoPrevious = controlState.value.isPreviousAvailable,
            )
        }
        updateMacOSCommandsEnabled()
    }

    private fun addMediaItemNotSet(
        mediaItem: GenericMediaItem,
        track: Track,
        source: QueueSource,
    ): Long {
        val rowId = track.rowId.takeIf { it != 0L } ?: mediaItem.rowId
        appendMediaItem(
            if (mediaItem.track === track && mediaItem.rowId == rowId && mediaItem.queueSource == source) mediaItem
            else mediaItem.asRow(track, source, rowId),
        )
        return rowId
    }

    private fun appendMediaItem(mediaItem: GenericMediaItem) {
        val wasEmpty = player.mediaItemCount == 0
        player.addMediaItem(mediaItem)
        if (wasEmpty) {
            player.prepare()
            player.playWhenReady = true
        }
    }

    private fun skipSegment(position: Long) {
        resetPositionSmoothing()
        if (position in 0..player.duration) {
            player.seekTo(position)
        } else if (position > player.duration) {
            player.seekToNext()
        }
        // SponsorBlock skip moves the position without going through onPlayerEvent; refresh presence
        // so Discord's client-side rendered progress bar reflects the new timestamps.
        if (controlState.value.isPlaying) {
            nowPlayingState.value.songEntity?.let { updateDiscordRpc(it) }
        }
    }

    private fun updateNotification() {
        updateNotificationJob?.cancel()
        updateNotificationJob =
            coroutineScope.launch {
                var id = (player.currentMediaItem?.mediaId ?: "")
                if (id.contains("Video")) {
                    id = id.removePrefix("Video")
                }
                val liked =
                    songRepository
                        .getSongById(id)
                        .singleOrNull()
                        ?.liked ?: false
                Logger.w("Check liked", liked.toString())
                _controlState.value = _controlState.value.copy(isLiked = liked)
                onUpdateNotification.invoke(
                    listOf(
                        GenericCommandButton.Like(liked),
                        GenericCommandButton.Repeat(repeatState = _controlState.value.repeatState),
                        GenericCommandButton.Radio,
                        GenericCommandButton.Shuffle(isShuffled = _controlState.value.isShuffle),
                    ),
                )
            }
    }

    // Region: Override functions
    override fun startProgressUpdate() {
        // Cancel any previous loop first: both onIsPlayingChanged(true) and PlayerEvent.PlayPause
        // land here, and VLC re-emits isPlaying=true on rebuffer/next-track, so a leaked loop
        // would otherwise multiply the UI updates and the periodic position writes (#2152).
        progressJob?.cancel()
        progressJob =
            coroutineScope.launch {
                // Persist the playback position to DataStore on this interval so a hard quit
                // or crash while playing still restores the correct position instead of
                // restarting the track from the beginning (#2152, parity with Android). The
                // position is otherwise only saved on pause / track change / release, which
                // misses uninterrupted playback.
                val positionPersistIntervalMs = 5_000L
                // 50 ms, which is only safe BECAUSE the published position is smoothed below.
                //
                // _simpleMediaState is a StateFlow of a data class, so a tick carrying the same
                // value as the previous one is swallowed and the UI gets nothing that round. While
                // this loop published mpv's raw number — a staircase changing three or four times a
                // second — most ticks were duplicates, and which ones survived depended on where
                // the tick happened to land: the clock visibly sped up and slowed down, and ticking
                // faster made it worse. The smoothed value is derived from the wall clock, so it
                // differs on every tick and nothing is swallowed. Rate is now free to choose, and
                // twice as many even steps reads better than half as many.
                val tickIntervalMs = 50L
                var sinceLastPositionSaveMs = 0L
                while (true) {
                    val intervalMs = if (AppOnScreen.onScreen.value) tickIntervalMs else OFF_SCREEN_TICK_MS
                    delay(intervalMs.milliseconds)
                    longTrackResume.onTick()
                    heardTrack.onTick()
                    _simpleMediaState.value = SimpleMediaState.Progress(smoothedPosition(player.currentPosition))
                    updateMacOSElapsedTime()
                    sinceLastPositionSaveMs += intervalMs
                    if (sinceLastPositionSaveMs >= positionPersistIntervalMs) {
                        sinceLastPositionSaveMs = 0
                        mayBeSaveRecentPosition()
                        if (player.isPlaying) saveLongTrackPosition()
                        // Riding the existing 5s tick instead of adding one: the scrobble point is
                        // half the track or four minutes, so five seconds of granularity is plenty
                        // and the 100ms loop stays as cheap as it was.
                        scrobbler.onProgress(player.currentPosition, player.isPlaying)
                    }
                }
            }
    }

    override fun startBufferedUpdate() {
        // Same reason as startProgressUpdate: this is reached once per track load and once per
        // stall, and stopBufferedUpdate only ever cancels the newest job — so without this every
        // earlier loop survives and keeps pushing Loading every 500 ms, forever. After a handful of
        // tracks those leaked loops drown out the progress updates that clear the loading flag.
        bufferedJob?.cancel()
        bufferedJob =
            coroutineScope.launch {
                while (true) {
                    delay(500)
                    _simpleMediaState.value =
                        SimpleMediaState.Loading(player.bufferedPercentage, player.duration)
                    // Tracks whose catalog metadata carries no duration would otherwise stay at
                    // 0:00 forever on desktop; VLC only knows the real length once the media is
                    // parsed, so backfill it here (parity with Android).
                    val current = nowPlayingState.value.songEntity
                    if (current?.durationSeconds == 0 && player.duration > 0L) {
                        _nowPlayingState.update {
                            it.copy(
                                songEntity =
                                    current.copy(
                                        durationSeconds = (player.duration / 1000).toInt(),
                                    ),
                            )
                        }
                    }
                }
            }
    }

    override fun stopProgressUpdate() {
        progressJob?.cancel()
        Logger.w(TAG, "stopProgressUpdate: ${progressJob?.isActive}")
    }

    override fun stopBufferedUpdate() {
        bufferedJob?.cancel()
        // Deliberately emits nothing. This runs when buffering *ends*, so publishing Loading here
        // said the opposite of what happened — and because it is the last write of
        // onIsLoadingChanged(false), it was the value the UI actually settled on.
    }

    override suspend fun onPlayerEvent(playerEvent: PlayerEvent) {
        when (playerEvent) {
            is PlayerEvent.UpdateVolume -> {
                Logger.w(TAG, "onPlayerEvent: UpdateVolume ${playerEvent.newVolume}")
                player.volume = playerEvent.newVolume
            }

            PlayerEvent.Backward -> {
                player.seekBack()
                // A seek moves the position and Discord renders the progress bar client-side from the
                // start/end timestamps (no periodic push), so refresh presence while playing.
                if (player.isPlaying) {
                    nowPlayingState.value.songEntity?.let { updateDiscordRpc(it) }
                }
            }

            PlayerEvent.Forward -> {
                player.seekForward()
                if (player.isPlaying) {
                    nowPlayingState.value.songEntity?.let { updateDiscordRpc(it) }
                }
            }

            PlayerEvent.PlayPause -> {
                if (player.isPlaying) {
                    stopProgressUpdate()
                    player.pause()
                } else {
                    player.play()
                    startProgressUpdate()
                }
            }

            PlayerEvent.Next -> {
                scrobbler.onSkipped()
                resetCrossfade()
                player.seekToNext()
            }

            PlayerEvent.Previous -> {
                scrobbler.onSkipped()
                resetCrossfade()
                player.seekToPrevious()
            }

            PlayerEvent.SkipToPrevious -> {
                scrobbler.onSkipped()
                resetCrossfade()
                player.seekToPreviousMediaItem()
            }

            PlayerEvent.Stop -> {
                stopProgressUpdate()
                player.stop()
                _nowPlayingState.value = NowPlayingTrackState.initial()
            }

            is PlayerEvent.UpdateProgress -> {
                resetPositionSmoothing()
                player.seekTo((player.duration * playerEvent.newProgress / 100).toLong())
                if (player.isPlaying) {
                    nowPlayingState.value.songEntity?.let { updateDiscordRpc(it) }
                }
            }

            PlayerEvent.Shuffle -> {
                // Not asked of the player: it switches on its own thread, and a second tap may come first.
                val isShuffle = !_controlState.value.isShuffle
                player.shuffleModeEnabled = isShuffle
                _controlState.value = _controlState.value.copy(isShuffle = isShuffle)
            }

            PlayerEvent.Repeat -> {
                when (player.repeatMode) {
                    PlayerConstants.REPEAT_MODE_OFF -> {
                        player.repeatMode = PlayerConstants.REPEAT_MODE_ALL
                        _controlState.value = _controlState.value.copy(repeatState = RepeatState.All)
                    }

                    PlayerConstants.REPEAT_MODE_ONE -> {
                        player.repeatMode = PlayerConstants.REPEAT_MODE_OFF
                        _controlState.value = _controlState.value.copy(repeatState = RepeatState.None)
                    }

                    PlayerConstants.REPEAT_MODE_ALL -> {
                        player.repeatMode = PlayerConstants.REPEAT_MODE_ONE
                        _controlState.value = _controlState.value.copy(repeatState = RepeatState.One)
                    }

                    else -> {
                        when (controlState.first().repeatState) {
                            RepeatState.None -> {
                                player.repeatMode = PlayerConstants.REPEAT_MODE_ALL
                                _controlState.value = _controlState.value.copy(repeatState = RepeatState.All)
                            }

                            RepeatState.One -> {
                                player.repeatMode = PlayerConstants.REPEAT_MODE_ALL
                                _controlState.value = _controlState.value.copy(repeatState = RepeatState.All)
                            }

                            RepeatState.All -> {
                                player.repeatMode = PlayerConstants.REPEAT_MODE_ONE
                                _controlState.value = _controlState.value.copy(repeatState = RepeatState.One)
                            }
                        }
                    }
                }
            }

            PlayerEvent.ToggleLike -> {
                toggleLike()
            }
        }
    }

    override fun toggleRadio() {
        coroutineScope.launch {
            val currentSong = nowPlayingState.value.songEntity ?: return@launch
            Logger.d(TAG, "toggleRadio: ${currentSong.title}")
            songRepository
                .getRadioFromEndpoint(
                    YouTubeWatchEndpoint(
                        videoId = currentSong.videoId,
                        playlistId = "RDAMVM${currentSong.videoId}",
                    ),
                ).collectLatest { res ->
                    val data = res.data
                    when (res) {
                        is Resource.Success if (data != null && data.first.isNotEmpty()) -> {
                            songRepository.updateDurationSeconds(currentSong.durationSeconds, currentSong.videoId)
                            setQueueData(
                                QueueData.Data(
                                    listTracks = data.first,
                                    firstPlayedTrack = data.first.first(),
                                    playlistId = "RDAMVM${currentSong.videoId}",
                                    playlistName = "\"${currentSong.title}\" Radio",
                                    playlistType = PlaylistType.RADIO,
                                    continuation = data.second,
                                ),
                            )
                            addMediaItem(currentSong.toGenericMediaItem(), playWhenReady = true)
                            loadPlaylistOrAlbum(0)
                        }

                        else -> {
                            Logger.e(TAG, "toggleRadio: ${res.message}")
                        }
                    }
                }
        }
    }

    override fun toggleLike() {
        Logger.w(TAG, "toggleLike: ${nowPlayingState.value.mediaItem.mediaId}")
        toggleLikeJob?.cancel()
        toggleLikeJob =
            coroutineScope.launch {
                var id = (player.currentMediaItem?.mediaId ?: "")
                if (id.contains("Video")) {
                    id = id.removePrefix("Video")
                }
                songRepository.updateLikeStatus(
                    id,
                    if (!(controlState.first().isLiked)) 1 else 0,
                )
                delay(200)
            }
    }

    override fun like(liked: Boolean) {
        _controlState.value = _controlState.value.copy(isLiked = liked)
    }

    override fun resetSongAndQueue() {
        reset()
        player.clearMediaItems()
        queue.forget()
    }

    override fun sleepStart(minutes: Int) = sleepTimer.start(minutes)

    override fun sleepAfterSongs(count: Int) = sleepTimer.startAfterSongs(count)

    override fun sleepAtQueueEnd() = sleepTimer.startAtQueueEnd()

    override fun sleepStop() {
        sleepTimer.stop()
        // "End of queue" holds back the radio Endless queue adds near the end: fetch it now.
        loadMoreNearTheEnd()
    }

    override fun onSongChosen(videoId: String) = dislikedSongs.onChosen(videoId)

    override fun onSongDisliked(videoId: String) = dislikedSongs.onDisliked(videoId)

    /** A different track started, however it came. Called before [nowPlayingState] turns to it. */
    private fun onAnotherTrack(mediaItem: GenericMediaItem) {
        val videoId = mediaItem.mediaId.removePrefix(MERGING_DATA_TYPE.VIDEO)
        val position = currentOrderIndex()
        sleepTimer.onTrackChanged()
        dislikedSongs.onTrackChanged(
            previousVideoId =
                nowPlayingState.value.mediaItem.mediaId
                    .removePrefix(MERGING_DATA_TYPE.VIDEO),
            videoId = videoId,
            following =
                queueData.value.data.listTracks
                    .getOrNull(position + 1),
            position = position,
        )
        // The queue saved at the last exit goes back to its own position.
        if (!restoreQueueMutex.isLocked) longTrackResume.onTrackStarted(videoId, backgroundScope)
    }

    /** Moves on from a disliked song that came up by itself. It does not count as one of the sleep timer's songs. */
    private fun leaveDislikedSong(song: SongEntity) {
        Logger.i(TAG, "Disliked on YouTube, moving on: ${song.videoId}")
        if (player.hasNextMediaItem()) {
            sleepTimer.onTrackSkippedByApp()
            resetCrossfade()
            player.seekToNext()
        } else {
            player.pause()
        }
    }

    /** Where the playing podcast or long track is, for "Resume podcasts and long tracks". */
    private fun saveLongTrackPosition() {
        val state = nowPlayingState.value
        val song = state.songEntity ?: return
        // For a moment after a track change the row is still the previous track's.
        if (state.mediaItem.mediaId.removePrefix(MERGING_DATA_TYPE.VIDEO) != song.videoId) return
        val position = (simpleMediaState.value as? SimpleMediaState.Progress)?.progress ?: return
        longTrackResume.save(song, position, backgroundScope)
    }

    override suspend fun removeFromQueue(rowIds: Set<Long>, canUndo: Boolean, all: Boolean): Boolean = queue.remove(rowIds, canUndo, all)

    override suspend fun clearQueued(): Boolean = queue.clearQueued()

    override fun undoQueueRemoval() = queue.undo()

    override suspend fun moveQueueRowsUp(rowIds: Set<Long>): Boolean = queue.moveUp(rowIds)

    override suspend fun moveQueueRow(rowId: Long, afterRowId: Long): Boolean = queue.moveAfter(rowId, afterRowId)

    override fun reshuffleQueue() = queue.reshuffle()

    override fun addMediaItem(
        mediaItem: GenericMediaItem,
        playWhenReady: Boolean,
    ) {
        queue.carry()
        startMediaItem(mediaItem.withSource(CONTEXT), playWhenReady)
    }

    private fun startMediaItem(mediaItem: GenericMediaItem, playWhenReady: Boolean) {
        player.clearMediaItems()
        player.setMediaItem(mediaItem)
        player.prepare()
        player.playWhenReady = playWhenReady
    }

    override fun clearMediaItems() {
        queue.carry()
        loadJob?.cancel()
        player.clearMediaItems()
    }

    override fun addMediaItemList(mediaItemList: List<GenericMediaItem>) {
        // Room rows are appended after the posted carry, clear and first row.
        coroutineScope.launch {
            for (mediaItem in mediaItemList) {
                appendMediaItem(mediaItem)
            }
            updateNextPreviousTrackAvailability()
        }
    }

    override fun playQueueRow(rowId: Long) {
        coroutineScope.launch {
            val tracks = queueData.value.data.listTracks
            if (queue.isRoom()) {
                val index = tracks.indexOfFirst { it.rowId == rowId }
                if (index >= 0) playMediaItemInMediaSource(index)
                return@launch
            }
            val item = player.getCurrentMediaTimeLine().firstOrNull { it.rowId == rowId } ?: return@launch
            scrobbler.onSkipped()
            dislikedSongs.onChosen(item.mediaId.removePrefix(MERGING_DATA_TYPE.VIDEO))
            queue.play(rowId)
        }
    }

    override fun playMediaItemInMediaSource(index: Int) {
        scrobbler.onSkipped()
        dislikedSongs.onChosen(
            queueData.value.data.listTracks
                .getOrNull(index)
                ?.videoId,
        )
        val i = if (player.shuffleModeEnabled) player.getUnshuffledIndex(index) else index
        player.seekTo(i, 0)
        player.prepare()
        player.playWhenReady = true
    }

    override fun currentSongIndex(): Int = player.currentMediaItemIndex

    override fun resetCrossfade() {
        _controlState.update {
            it.copy(
                isCrossfading = false,
            )
        }
    }

    override fun shufflePlaylist(firstRowId: Int) {
        val playlistId = _queueData.value.data.playlistId ?: return
        val firstPlayedTrack = _queueData.value.data.firstPlayedTrack ?: return
        if (!playlistId.startsWith(LOCAL_PLAYLIST_ID)) return
        loadJob?.cancel()
        loadJob = coroutineScope.launch {
            songRepository.insertSong(firstPlayedTrack.toSongEntity()).collect {
                Logger.w(TAG, "Inserted song: ${firstPlayedTrack.title}")
            }
            firstPlayedTrack.durationSeconds?.let {
                songRepository.updateDurationSeconds(it, firstPlayedTrack.videoId)
            }
            addMediaItem(firstPlayedTrack.toGenericMediaItem(), playWhenReady = true)
            queue.placeCarried()
            val longId = playlistId.replace(LOCAL_PLAYLIST_ID, "").toLong()
            // The playlist's real rows, one per copy of a song, minus the one already playing.
            // Not positions: they keep a gap after a removal and stop matching `tracks` after a
            // move, so a list of positions left songs out or played the first one twice.
            val rowIds =
                localPlaylistRepository.getPlaylistRows(longId).map { it.id }.toMutableList().apply {
                    remove(firstRowId)
                }
            ensureActive()
            Logger.d(TAG, "shufflePlaylist: ${rowIds.size} rows left to shuffle")
            rowIds.shuffle()
            _queueData.update {
                it.copy(
                    // After the prefix: the batch offset, then the shuffled row ids
                    data =
                        it.data.copy(
                            continuation = if (rowIds.isEmpty()) null else "SHUFFLE0_${fromListIntToString(rowIds)}",
                        ),
                )
            }
            finishQueueLoad()
            if (rowIds.isNotEmpty()) loadMore()
        }
    }

    override fun loadMore() {
        coroutineScope.launch { loadMoreOnPlayer() }
    }

    private fun loadMoreOnPlayer() {
        val snapshot = queueData.value
        if (snapshot.queueState != QueueData.StateSource.STATE_INITIALIZED || queue.filling > 0 || queue.isRoom()) return
        val playlistId = snapshot.data.playlistId
        val continuation = snapshot.data.continuation
        // Downloaded music only: a local playlist still pages from the database.
        if (AppNetwork.current.offlineOnly && !(continuation != null && playlistId?.startsWith(LOCAL_PLAYLIST_ID) == true)) return
        if (continuation != null && playlistId != null) {
            if (playlistId.startsWith(LOCAL_PLAYLIST_ID)) {
                _queueData.update { it.copy(queueState = QueueData.StateSource.STATE_INITIALIZING) }
                loadJob = coroutineScope.launch {
                    val longId =
                        try {
                            playlistId.replace(LOCAL_PLAYLIST_ID, "").toLong()
                        } catch (e: NumberFormatException) {
                            return@launch
                        }
                    Logger.w("Check loadMore", longId.toString())
                    if (continuation.startsWith("SHUFFLE")) {
                        val regex = Regex("(?<=SHUFFLE)\\d+(?=_)")
                        var offset = regex.find(continuation)?.value?.toInt() ?: return@launch
                        val posString = continuation.removePrefix("SHUFFLE${offset}_")
                        val rowIds = fromStringToListInt(posString) ?: return@launch
                        val theLastLoad = 50 * (offset + 1) >= rowIds.size
                        localPlaylistRepository
                            .getPlaylistPairSongByRowIds(
                                longId,
                                rowIds.subList(50 * offset, if (theLastLoad) rowIds.size else 50 * (offset + 1)),
                            ).singleOrNull()
                            ?.let { pair ->
                                Logger.w("Check loadMore response", pair.size.toString())
                                songRepository.getSongsByListVideoId(pair.map { it.songId }).lastOrNull()?.let { songs ->
                                    if (songs.isNotEmpty()) {
                                        delay(300)
                                        loadMoreCatalog(songs.toArrayListTrack())
                                        ensureActive()
                                        offset++
                                        _queueData.update {
                                            it.copy(
                                                data =
                                                    it.data.copy(
                                                        continuation =
                                                            if (!theLastLoad) {
                                                                "SHUFFLE${offset}_$posString"
                                                            } else {
                                                                null
                                                            },
                                                    ),
                                            )
                                        }
                                    }
                                }
                            }
                    }
                }
            } else {
                _queueData.update { it.copy(queueState = QueueData.StateSource.STATE_INITIALIZING) }
                loadJob = coroutineScope.launch {
                    val response = songRepository.getContinueTrack(playlistId, continuation).lastOrNull()
                    ensureActive()
                    val tracks = response?.first
                    if (response != null && tracks != null) {
                        loadMoreCatalog(tracks)
                        ensureActive()
                        _queueData.update { it.copy(data = it.data.copy(continuation = response.second)) }
                    } else {
                        _queueData.update { it.copy(data = it.data.copy(continuation = null)) }
                        if (!extendQueue(afterFailedPage = true)) finishQueueLoad()
                    }
                }
            }
        } else {
            _queueData.update { it.copy(queueState = QueueData.StateSource.STATE_INITIALIZING) }
            loadJob = coroutineScope.launch {
                if (!extendQueue()) finishQueueLoad()
            }
        }
    }

    private suspend fun extendQueue(afterFailedPage: Boolean = false): Boolean {
        val data = queueData.value.data
        if (sleepTimerState.value.atQueueEnd || AppNetwork.current.offlineOnly || queue.isRoom()) return false
        if (data.playlistId != REPLAY_MIX_PLAYLIST_ID && dataStoreManager.endlessQueue.first() != TRUE) return false
        currentCoroutineContext().ensureActive()
        if (!data.isRadio && player.repeatMode == PlayerConstants.REPEAT_MODE_ALL) return false
        val lastTrack = queueData.value.data.listTracks.lastOrNull { it.queueSource != QUEUED } ?: return false
        val radioId = "RDAMVM${lastTrack.videoId}"
        if (afterFailedPage && radioId == data.playlistId) return false
        _queueData.update {
            it.copy(
                data = it.data.copy(
                    playlistId = radioId,
                    playlistType = PlaylistType.RADIO,
                    extension = if (data.isRadio) null else EndlessExtension.RUNNING,
                ),
            )
        }
        loadRelated(lastTrack.videoId, if (data.isRadio) continuationSource else RECOMMENDED)
        return true
    }

    override fun getRelated(videoId: String) {
        loadJob?.cancel()
        _queueData.update { it.copy(queueState = QueueData.StateSource.STATE_INITIALIZING) }
        loadJob = coroutineScope.launch {
            queue.placeCarried()
            if (AppNetwork.current.offlineOnly) {
                finishQueueLoad()
            } else {
                loadRelated(videoId, RECOMMENDED)
            }
        }
    }

    private suspend fun loadRelated(videoId: String, source: QueueSource) {
        continuationSource = source
        songRepository.getRelatedData(videoId).collect { response ->
            currentCoroutineContext().ensureActive()
            when (response) {
                is Resource.Success -> {
                    loadMoreCatalog(response.data?.first.orEmpty(), source)
                    currentCoroutineContext().ensureActive()
                    _queueData.update { it.copy(data = it.data.copy(continuation = response.data?.second)) }
                }

                is Resource.Error -> {
                    Logger.d(TAG, "getRelated: ${response.message}")
                    _queueData.update { it.copy(data = it.data.copy(continuation = null)) }
                    finishQueueLoad()
                }
            }
        }
    }

    override fun setQueueData(queueData: QueueData.Data) {
        fun Track.asContext(): Track =
            if (queueSource == CONTEXT && rowId == 0L) this else copy(queueSource = CONTEXT, rowId = 0L)

        setLoadSource(
            queueData.copy(
                listTracks = if (queueData.listTracks.any { it.queueSource != CONTEXT || it.rowId != 0L }) {
                    queueData.listTracks.map { it.asContext() }
                } else {
                    queueData.listTracks
                },
                firstPlayedTrack = queueData.firstPlayedTrack?.asContext(),
            ),
        )
    }

    private fun setLoadSource(data: QueueData.Data) {
        loadJob?.cancel()
        loadSource = data.listTracks
        continuationSource = CONTEXT
        _queueData.update {
            it.copy(
                queueState = QueueData.StateSource.STATE_CREATED,
                data = data.copy(
                    listTracks = it.data.listTracks,
                    playingRowId = it.data.playingRowId,
                    undoCount = it.data.undoCount,
                ),
            )
        }
        // A continuation must not join the album snapshot used by crossfade.
        player.albumTrackIds =
            if (data.playlistType == PlaylistType.ALBUM) data.listTracks.mapTo(HashSet()) { it.videoId } else emptySet()
        Logger.d(TAG, "setQueueData: ${data.listTracks.size} tracks")
    }

    override fun getCurrentMediaItem(): GenericMediaItem? = player.currentMediaItem

    override fun reset() {
        // Another queue starts. What still fills the one before, the saved queue coming back at start
        // included, would go on into this one: its songs mixed in and the player moved to its place.
        restoreJob?.cancel()
        loadJob?.cancel()
        loadSource = emptyList()
        continuationSource = CONTEXT
        _queueData.value = QueueData()
    }

    private suspend fun load(index: Int?) {
        queue.filling++
        _queueData.update { it.copy(queueState = QueueData.StateSource.STATE_INITIALIZING) }
        try {
            queue.placeCarried()
            val front = updateCatalog(index)
            currentCoroutineContext().ensureActive()
            queue.landed(front)
            finishQueueLoad()
        } finally {
            queue.filling--
        }
        currentCoroutineContext().ensureActive()
        syncRecommended(loadMore = false)
    }

    private fun finishQueueLoad() {
        _queueData.update { it.copy(queueState = QueueData.StateSource.STATE_INITIALIZED) }
        queue.publish()
        updateNextPreviousTrackAvailability()
    }

    private suspend fun loadMoreCatalog(listTrack: List<Track>, source: QueueSource = continuationSource) {
        queue.loading++
        try {
            for (track in listTrack) {
                currentCoroutineContext().ensureActive()
                val item = queue.itemFor(track, source, keepRowId = false)
                currentCoroutineContext().ensureActive()
                appendMediaItem(item)
            }
        } finally {
            queue.loading--
        }
        finishQueueLoad()
        trimRadioHistoryIfNeeded()
    }

    private suspend fun updateCatalog(index: Int?): Set<Long> {
        val source = loadSource
        val current = index?.let { source.getOrNull(it) }
        val front = HashSet<Long>()
        queue.loading++
        try {
            for ((position, track) in source.withIndex()) {
                currentCoroutineContext().ensureActive()
                if (track !== current || position != index) {
                    val item = queue.itemFor(track, track.queueSource)
                    currentCoroutineContext().ensureActive()
                    val rowId = addMediaItemNotSet(item, track = item.track ?: track, source = track.queueSource)
                    if (index != null && position < index) front.add(rowId)
                }
                if ((position + 1) % 100 == 0 && position != source.lastIndex) {
                    queue.publish()
                    updateNextPreviousTrackAvailability()
                    delay(200)
                }
            }
        } finally {
            queue.loading--
        }
        queue.publish()
        return front
    }

    override fun loadPlaylistOrAlbum(index: Int?) {
        loadJob?.cancel()
        loadJob = coroutineScope.launch { load(index) }
    }

    override fun currentOrderIndex(): Int {
        val data = queueData.value.data
        val index = data.playingIndex
        if (index >= 0) return index
        return if (player.shuffleModeEnabled) {
            data.listTracks.indexOfLast {
                it.videoId == player.currentMediaItem?.mediaId
            }
        } else {
            currentSongIndex()
        }
    }

    override fun setCurrentSongIndex(index: Int) {
        _currentSongIndex.value = index
    }

    override suspend fun addToQueue(tracks: List<Track>, next: Boolean, source: QueueSource): Boolean {
        if (tracks.isEmpty()) return false
        var added = false
        coroutineScope.launch {
            if (player.mediaItemCount == 0) {
                loadMoreCatalog(listOf(tracks.first()), CONTEXT)
                added = player.mediaItemCount > 0
                queue.add(tracks.subList(1, tracks.size), next, source)
            } else {
                added = queue.add(tracks, next, source)
            }
        }.join()
        return added
    }

    override suspend fun <T> loadMediaItem(
        anyTrack: T,
        type: String,
        index: Int?,
    ) {
        scrobbler.onSkipped()
        val track =
            when (anyTrack) {
                is Track -> anyTrack
                is SongEntity -> anyTrack.toTrack()
                else -> return
            }
        if (track.isExplicit && dataStoreManager.explicitContentEnabled.first() == FALSE) {
            showToast(ToastType.ExplicitContent)
            queue.publish()
            return
        }
        // Downloaded music only: a song picked on its own plays only if it is downloaded. A playlist or
        // album still loads, and its tracks that are not downloaded are passed over as they come up.
        if (AppNetwork.current.offlineOnly &&
            type in setOf(SONG_CLICK, VIDEO_CLICK, SHARE) &&
            songRepository.getSongById(track.videoId).first()?.downloadState != DownloadState.STATE_DOWNLOADED
        ) {
            showToast(ToastType.NotDownloaded)
            queue.publish()
            return
        }
        songRepository.insertSong(track.toSongEntity()).singleOrNull()?.let {
            Logger.d(TAG, "Inserted song: ${track.title}")
        }
        dislikedSongs.onChosen(track.videoId)
        track.durationSeconds?.let {
            songRepository.updateDurationSeconds(it, track.videoId)
        }
        addMediaItem(track.toGenericMediaItem(), playWhenReady = type != RECOVER_TRACK_QUEUE)
        when (type) {
            SONG_CLICK, VIDEO_CLICK, SHARE -> {
                getRelated(track.videoId)
            }

            PLAYLIST_CLICK, ALBUM_CLICK, RADIO_CLICK -> {
                loadPlaylistOrAlbum(index)
            }
        }
    }

    override fun getPlayerDuration(): Long = player.duration

    override fun getProgress(): Long = player.currentPosition

    /**
     * The queue in the playlist's own order, for saving. With shuffle on, listTracks follows the
     * shuffled order, and saving it that way froze one shuffle: the next launch restored the queue with
     * shuffle off and played that shuffle again, in the same order every day (#2814). Kept as it is
     * whenever a row is not the one the player holds there: the two are briefly out of step.
     *
     * A queued song the current fade is leaving is not saved: it would come back as the next song.
     */
    private fun inPlaylistOrder(tracks: List<Track>): List<Track> {
        fun kept(rows: List<Track>) = rows.filterNot { it.queueSource == QUEUED && it.rowId == queue.leftRowId }

        if (!player.shuffleModeEnabled || tracks.size != player.mediaItemCount) return kept(tracks)
        val original = arrayOfNulls<Track>(tracks.size)
        try {
            tracks.forEachIndexed { shuffled, track ->
                val index = player.getUnshuffledIndex(shuffled)
                if (index !in original.indices || original[index] != null) return kept(tracks)
                if (player.getMediaItemAt(index)?.rowId != track.rowId) return kept(tracks)
                original[index] = track
            }
        } catch (e: IndexOutOfBoundsException) {
            return kept(tracks)
        }
        return original.filterNotNull().let(::kept)
    }

    override fun mayBeSaveRecentSong(runBlocking: Boolean) = saveRecentSong(runBlocking)

    /** [startsNow]: the row has just come on, and the player can still report the position of the one before. */
    private fun saveRecentSong(
        runBlocking: Boolean = false,
        startsNow: Boolean = false,
    ) {
        val unit =
            suspend {
                // Song, row and position from the player in one go: nowPlayingState still holds the song
                // before right after a change, and a queued one has left the list by then. Skipped while
                // the queue is being loaded, or the next start would find half of it.
                val current = player.currentMediaItem
                val snapshot = queueData.value
                if (current != null && snapshot.queueState == QueueData.StateSource.STATE_INITIALIZED) {
                    val position = if (startsNow) 0L else player.contentPosition
                    val tracks = inPlaylistOrder(snapshot.data.listTracks)
                    dataStoreManager.saveRecentSong(current.mediaId.removePrefix(MERGING_DATA_TYPE.VIDEO), position, current.rowId)
                    dataStoreManager.setPlaylistFromSaved(snapshot.data.playlistName.orEmpty())
                    Logger.i("Check recover queue", "Saved ${tracks.size} tracks for the next launch")
                    songRepository.recoverQueue(tracks)
                }
            }
        if (runBlocking) {
            runBlocking { unit() }
        } else {
            coroutineScope.launch { unit() }
        }
    }

    /**
     * Lightweight periodic persistence of just the playback position (#2152).
     * Unlike [mayBeSaveRecentSong] this does NOT rewrite the whole saved queue, so it is
     * cheap enough to call every few seconds while a track plays uninterrupted. The saved
     * media id + position are what [mayBeRestoreQueue] reads to resume after a process kill.
     */
    private fun mayBeSaveRecentPosition() {
        coroutineScope.launch {
            val current = player.currentMediaItem ?: return@launch
            dataStoreManager.saveRecentSong(current.mediaId.removePrefix(MERGING_DATA_TYPE.VIDEO), player.contentPosition, current.rowId)
        }
    }

    override fun mayBeNormalizeVolume() {
//        runBlocking {
//            normalizeVolume = dataStoreManager.normalizeVolume.first() == TRUE
//        }
//        if (!normalizeVolume) {
//            // TODO: loudness enhancer
//            volumeNormalizationJob?.cancel()
//            player.volume = 1f
//            return
//        }
//
//        if (loudnessEnhancer == null && player.audioSessionId != PlayerConstants.AUDIO_SESSION_ID_UNSET) {
//            try {
//                loudnessEnhancer = LoudnessEnhancer(player.audioSessionId)
//            } catch (e: Exception) {
//                Logger.e(TAG, "mayBeNormalizeVolume: ${e.message}")
//                e.printStackTrace()
//            }
//        }

//        player.currentMediaItem?.mediaId?.let { songId ->
//            val videoId =
//                if (songId.contains("Video")) {
//                    songId.removePrefix("Video")
//                } else {
//                    songId
//                }
//            volumeNormalizationJob?.cancel()
//            volumeNormalizationJob =
//                coroutineScope.launch(Dispatchers.Main) {
//                    fun Float?.toMb() = ((this ?: 0f) * 100).toInt()
//                    streamRepository
//                        .getFormatFlow(videoId)
//                        .cancellable()
//                        .distinctUntilChanged()
//                        .collectLatest { format ->
//                            if (format != null) {
//                                val loudnessMb =
//                                    format.loudnessDb.toMb().let {
//                                        if (it !in -2000..2000) {
//                                            0
//                                        } else {
//                                            it
//                                        }
//                                    }
//                                Logger.d(TAG, "Loudness: ${format.loudnessDb} db, $loudnessMb")
//                                try {
//                                    loudnessEnhancer?.setTargetGain(0f.toMb() - loudnessMb)
//                                    loudnessEnhancer?.enabled = true
//                                    Logger.w(
//                                        TAG,
//                                        "mayBeNormalizeVolume: ${loudnessEnhancer?.targetGain}",
//                                    )
//                                } catch (e: Exception) {
//                                    Logger.e(TAG, "mayBeNormalizeVolume: ${e.message}")
//                                    e.printStackTrace()
//                                }
//                                try {
//                                    secondLoudnessEnhancer?.setTargetGain(0f.toMb() - loudnessMb)
//                                    secondLoudnessEnhancer?.enabled = true
//                                    Logger.w(
//                                        TAG,
//                                        "mayBeNormalizeVolume: ${secondLoudnessEnhancer?.targetGain}",
//                                    )
//                                } catch (e: Exception) {
//                                    Logger.e(TAG, "mayBeNormalizeVolume: ${e.message}")
//                                    e.printStackTrace()
//                                }
//                            }
//                        }
//                }
//        }
    }

    override fun mayBeSavePlaybackState() {
        if (runBlocking { dataStoreManager.saveStateOfPlayback.first() } == TRUE) {
            runBlocking {
                dataStoreManager.recoverShuffleAndRepeatKey(
                    player.shuffleModeEnabled,
                    player.repeatMode,
                )
            }
        }
    }

    override fun mayBeRestoreQueue() {
        restoreJob = coroutineScope.launch { restoreSavedQueue(playWhenReady = false) }
    }

    override suspend fun restoreQueueAndPlay(): Boolean = restoreSavedQueue(playWhenReady = true)

    /**
     * Loads the persisted queue back into the player.
     *
     * [playWhenReady] separates startup restore (prime the player only) from playback
     * resumption - a `play` from MPRIS, SMTC or NowPlayingCenter while nothing is loaded -
     * which has to end up playing. Serialized so the two callers cannot load the queue twice;
     * see the Android handler for why resumption starts the track before the queue behind it.
     */
    private suspend fun restoreSavedQueue(playWhenReady: Boolean): Boolean =
        restoreQueueMutex.withLock {
            if (player.mediaItemCount > 0) {
                // Already restored, or the app was running all along.
                if (playWhenReady) player.play()
                return@withLock true
            }
            val recentTrack =
                songRepository
                    .getSongById(dataStoreManager.recentMediaId.first())
                    .lastOrNull()
                    ?.toTrack() ?: return@withLock false
            // Loading an item can save a new position before the rest of the queue is restored.
            val savedPosition = dataStoreManager.recentPosition.first().toLongOrNull() ?: 0L
            val savedRowId = dataStoreManager.recentRowId.first()
            val savedTracks =
                songRepository
                    .getSavedQueue()
                    .singleOrNull()
                    ?.firstOrNull()
                    ?.listTrack
                    .orEmpty()
            val savedName = dataStoreManager.playlistFromSaved.first()
            if (player.mediaItemCount > 0) {
                if (playWhenReady) player.play()
                return@withLock true
            }
            val savedIndex = savedTracks.indexOfFirst { savedRowId != 0L && it.rowId == savedRowId && it.videoId == recentTrack.videoId }
                .takeIf { it >= 0 } ?: savedTracks.indexOfFirst { it.videoId == recentTrack.videoId }
            val currentPlayingTrack = savedTracks.getOrNull(savedIndex) ?: recentTrack
            val listTracks = ArrayList<Track>(savedTracks.size)
            val waiting = ArrayList<GenericMediaItem>()
            var index = 0
            if (savedIndex < 0) listTracks.add(currentPlayingTrack)
            for ((position, track) in savedTracks.withIndex()) {
                if (position == savedIndex) index = listTracks.size
                if (track.queueSource == QUEUED && position != savedIndex) {
                    val item = track.toGenericMediaItem()
                    waiting.add(item.asRow(track, QUEUED, track.rowId.takeIf { it != 0L } ?: item.rowId))
                } else {
                    listTracks.add(track)
                }
            }
            setLoadSource(
                QueueData.Data(
                    listTracks = listTracks,
                    firstPlayedTrack = currentPlayingTrack,
                    playlistId = LOCAL_PLAYLIST_ID_SAVED_QUEUE,
                    playlistName = savedName,
                    playlistType = PlaylistType.PLAYLIST,
                    extension = EndlessExtension.RUNNING.takeIf {
                        listTracks.any { it.queueSource == RECOMMENDED } && listTracks.count { it.queueSource == CONTEXT } > 1
                    },
                ),
            )
            queue.hold(waiting)
            val item = currentPlayingTrack.toGenericMediaItem()
            val row = item.asRow(currentPlayingTrack, currentPlayingTrack.queueSource, currentPlayingTrack.rowId.takeIf { it != 0L } ?: item.rowId)
            // The listener was on this track when the app closed, so a dislike does not move it on now.
            dislikedSongs.onChosen(currentPlayingTrack.videoId)
            startMediaItem(row, playWhenReady = playWhenReady)
            loadPlaylistOrAlbum(index = index)
            loadJob?.join()
            resetCrossfade()
            player.seekTo(player.currentMediaItemIndex, savedPosition)
            // Announce the restored position once. Nothing plays after a restore
            // (playWhenReady = false above), and startProgressUpdate only runs while
            // isPlaying — so no state is ever published and the UI sits at 0:00 on a
            // queue the user left half-finished, until they press play.
            _simpleMediaState.value = SimpleMediaState.Progress(savedPosition)
            true
        }

    override fun shouldReleaseOnTaskRemoved() =
        runBlocking {
            dataStoreManager.killServiceOnExit.first() == TRUE
        }

    override fun release() {
        Logger.w("ServiceHandler", "Starting release process")
        nypc?.removeListener()
        // Release macOS media integration
        clearMacOSNowPlayingInfo()
        macOSMediaIntegration?.release()
        try {
            if (discordRPC?.isRpcRunning() == true) {
                discordRPC?.closeRPC()
            }
            discordRPC = null
            // Save state first
            mayBeSaveRecentSong(true)
            mayBeSavePlaybackState()

            // Stop and release player
            player.removeListener(this)

            // Release audio effects
//            try {
//                loudnessEnhancer?.enabled = false
//                loudnessEnhancer?.release()
//                loudnessEnhancer = null
//
//                secondLoudnessEnhancer?.enabled = false
//                secondLoudnessEnhancer?.release()
//                secondLoudnessEnhancer = null
//            } catch (e: Exception) {
//                Logger.e("ServiceHandler", "Error releasing audio effects ${e.message}")
//            }

            // Cancel all jobs
            progressJob?.cancel()
            progressJob = null
            bufferedJob?.cancel()
            bufferedJob = null
            sleepTimer.stop()
            volumeNormalizationJob?.cancel()
            volumeNormalizationJob = null
            toggleLikeJob?.cancel()
            toggleLikeJob = null
            updateNotificationJob?.cancel()
            updateNotificationJob = null
            loadJob?.cancel()
            loadJob = null
            songEntityJob?.cancel()
            songEntityJob = null
            getSkipSegmentsJob?.cancel()
            getSkipSegmentsJob = null
            getFormatJob?.cancel()
            getFormatJob = null
            jobWatchtime?.cancel()
            jobWatchtime = null
            getDataOfNowPlayingTrackStateJob?.cancel()
            getDataOfNowPlayingTrackStateJob = null
            rpcSenderJob?.cancel()
            rpcSenderJob = null

            // Cancel coroutine scope
            coroutineScope.cancel()
            backgroundScope.cancel()

            Logger.w("ServiceHandler", "Handler released successfully. Scope active: ${coroutineScope.isActive}")
        } catch (e: Exception) {
            Logger.e("ServiceHandler", "Error during release ${e.message}")
        }
    }

    override fun onVolumeChanged(volume: Float) {
        super.onVolumeChanged(volume)
        // The app's own volume; the computer's comes from the loop that asks it every second.
        pauseWhenMuted.onVolume(muted = volume <= 0f || systemOutputMuted)
        _controlState.update {
            it.copy(
                volume = volume,
            )
        }
    }

    override fun onPlaybackStateChanged(playbackState: Int) {
        val loaded =
            player.bufferedPosition.let {
                if (it > 0) {
                    it
                } else {
                    0
                }
            }
        val current =
            player.currentPosition.let {
                if (it > 0) {
                    it
                } else {
                    0
                }
            }
        when (playbackState) {
            PlayerConstants.STATE_IDLE -> {
                _simpleMediaState.value = SimpleMediaState.Initial
                Logger.d(TAG, "onPlaybackStateChanged: Idle")
            }

            PlayerConstants.STATE_ENDED -> {
                _simpleMediaState.value = SimpleMediaState.Ended
                Logger.d(TAG, "onPlaybackStateChanged: Ended")
            }

            PlayerConstants.STATE_READY -> {
                Logger.d(TAG, "onPlaybackStateChanged: Ready")
                _simpleMediaState.value = SimpleMediaState.Ready(player.duration)
            }

            else -> {
                if (current >= loaded) {
                    _simpleMediaState.value = SimpleMediaState.Buffering(player.currentPosition)
                    Logger.d(TAG, "onPlaybackStateChanged: Buffering")
                }
            }
        }
    }

    override fun onIsPlayingChanged(isPlaying: Boolean) {
        coroutineScope.launch { scrobbler.onPlayingChanged(isPlaying, player.currentPosition) }
        _controlState.value = _controlState.value.copy(isPlaying = isPlaying)
        if (isPlaying) {
            pauseWhenMuted.onPlaying()
            startProgressUpdate()
            nowPlayingState.value.songEntity?.let { updateDiscordRpc(it) }
        } else {
            stopProgressUpdate()
            mayBeSaveRecentSong()
            saveLongTrackPosition()
            mayBeSavePlaybackState()
            if (discordRPC?.isRpcRunning() == true) {
                discordRPC?.closeRPC()
            }
        }
        updateNextPreviousTrackAvailability()
        updateMacOSPlaybackState(isPlaying)
    }

    override fun onSeeked(positionMs: Long) {
        // Paused, the progress ticker is stopped, so nothing else tells the UI the position moved:
        // every seek bar, clock and lyric line would wait for play to catch up (#2480). Unlike the
        // Android twin there is no Discord refresh here: each seek branch already does it.
        if (!player.isPlaying) {
            _simpleMediaState.value = SimpleMediaState.Progress(positionMs)
        }
    }

    override fun onMediaItemTransition(
        mediaItem: GenericMediaItem?,
        reason: Int,
    ) {
        val isAnotherRow = mediaItem?.rowId != _nowPlaying.value?.rowId
        val anotherCopy = queue.onTransition(mediaItem)
        resetPositionSmoothing()
        Logger.w(TAG, "Checking current state before transition ${simpleMediaState.value}")
        val lastPlayed = nowPlayingState.value.songEntity
        val currentState = simpleMediaState.value
        val listenEnded = heardTrack.onTransition(nowPlayingState.value.mediaItem.mediaId, mediaItem?.mediaId, anotherCopy)
        if (listenEnded &&
            currentState is SimpleMediaState.Progress &&
            lastPlayed != null &&
            lastPlayed.durationSeconds > 0 &&
            lastPlayed.videoId != dislikedSongs.unheardVideoId
        ) {
            mayBeTrackingListeningLocal(lastPlayed, currentState.progress)
        }
        Logger.w(TAG, "Smooth Switching Transition Current Position: ${player.currentPosition}")
        mayBeNormalizeVolume()
        Logger.w(TAG, "REASON onMediaItemTransition: $reason")
        Logger.d(TAG, "Media Item Transition Media Item: ${mediaItem?.metadata?.title}")
        if (mediaItem?.mediaId != _nowPlaying.value?.mediaId || anotherCopy) {
            _nowPlaying.value = mediaItem
        }
        if (mediaItem?.mediaId != nowPlayingState.value.mediaItem.mediaId || anotherCopy) {
            Logger.w(TAG, "onMediaItemTransition: ${mediaItem?.mediaId}")
            if (mediaItem != null) {
                onAnotherTrack(mediaItem)
                getDataOfNowPlayingState(mediaItem)
            } else {
                _nowPlayingState.update {
                    NowPlayingTrackState
                        .initial()
                }
            }
        } else if (mediaItem != null) {
            // Repeat-one replays the same mediaId without reloading now-playing data, so the RPC
            // timestamps would otherwise keep the previous play's start/end. Refresh them so Discord's
            // progress bar restarts with the track.
            nowPlayingState.value.songEntity?.let { updateDiscordRpc(it) }
            if (player.repeatMode == PlayerConstants.REPEAT_MODE_ONE) sleepTimer.onTrackChanged()
        }
        syncRecommended()
        updateNextPreviousTrackAvailability()
        updateNotification()
        if (player.currentMediaItemIndex == 0) {
            resetCrossfade()
        }
        saveRecentSong(startsNow = isAnotherRow)
    }

    private fun syncRecommended(loadMore: Boolean = true) {
        if (queue.filling > 0) return
        val cut = queueData.value.data.extension != null && (
            player.repeatMode == PlayerConstants.REPEAT_MODE_ALL ||
                runBlocking { dataStoreManager.endlessQueue.first() != TRUE }
        )
        if (cut) {
            loadJob?.cancel()
            _queueData.update {
                it.copy(
                    queueState = QueueData.StateSource.STATE_INITIALIZED,
                    data = it.data.copy(continuation = null, extension = EndlessExtension.CUT),
                )
            }
            queue.dropRecommended { queueData.value.data.extension == EndlessExtension.CUT }
        } else if (loadMore) {
            loadMoreNearTheEnd()
        }
    }

    /** Asks for the next page when fewer than two rows are left in play order. */
    private fun loadMoreNearTheEnd() {
        val snapshot = queueData.value
        val data = snapshot.data
        if (snapshot.queueState != QueueData.StateSource.STATE_INITIALIZED) return
        val size = data.listTracks.size
        val nearEnd = if (data.playingRowId != null) {
            data.upcoming.size < 2
        } else {
            size - player.currentMediaItemIndex in 0 until 3
        }
        if (!nearEnd) return
        if (data.continuation != null || data.playlistId == REPLAY_MIX_PLAYLIST_ID ||
            ((data.isRadio || player.repeatMode != PlayerConstants.REPEAT_MODE_ALL) &&
                runBlocking { dataStoreManager.endlessQueue.first() == TRUE })
        ) {
            loadMore()
        }
    }

    private fun mayBeTrackingListeningLocal(
        song: SongEntity,
        currentPositionMillis: Long,
    ) {
        coroutineScope.launch {
            val trackingEnabled = dataStoreManager.localTrackingEnabled.first() == TRUE
            if (!trackingEnabled) {
                return@launch
            }
            val percent = (currentPositionMillis / (song.durationSeconds * 1000f))
            Logger.w(TAG, "${song.title} - $currentPositionMillis ms listened, duration: ${song.durationSeconds * 1000} ms, percent: $percent")
            if (percent < 0.2f) {
                Logger.d(TAG, "Not enough listening time for ${song.title}, skipping tracking")
                return@launch
            }
            Logger.d(TAG, "Tracking listening for ${song.title} at position $currentPositionMillis ms")
            analyticsRepository
                .insertPlaybackEvent(
                    videoId = song.videoId,
                    channelIds = song.artistId ?: emptyList(),
                    albumBrowseId = song.albumId,
                    durationSecond = song.durationSeconds.toLong(),
                    listenedSecond =
                        if (percent >= 0.8f) {
                            song.durationSeconds.toLong()
                        } else {
                            (currentPositionMillis / 1000)
                        },
                ).collect {
                    Logger.d(TAG, "Inserted playback event for ${song.title}: $it")
                }
        }
    }

    private fun updateDiscordRpc(song: SongEntity) {
        coroutineScope.launch {
            // Grab the sequence number as the FIRST statement — before any suspension point — so it
            // reflects true event order. A monotonic counter (not wall-clock time) so an NTP/manual
            // clock step backward can't freeze the ordering guard in the sender (Fix A).
            val seq = rpcEventSeq.incrementAndGet()
            val snapshot =
                RpcSnapshot(
                    song = song,
                    progressMs = getProgress(),
                    durationMs = getPlayerDuration(),
                    speed = dataStoreManager.playbackSpeed.first(),
                    seq = seq,
                )
            // Compare-and-keep-newest: the playbackSpeed.first() suspend above means two calls to
            // updateDiscordRpc() can interleave and resolve out of order, so a plain `.value = ...`
            // write could let an older call clobber a newer one. Keep whichever has the higher seq.
            rpcSnapshotFlow.update { cur -> if (cur == null || seq >= cur.seq) snapshot else cur }
        }
    }

    override fun onTracksChanged(tracks: GenericTracks) {
        Logger.d(TAG, "onTracksChanged: ${tracks.groups.size}")
    }

    /** The row already left, so a late player error cannot skip it twice. */
    private var passedOver: Long? = null

    /** Entries passed over in a row; once it covers the queue (Repeat all), playback stops as at its end. */
    private var passOverStreak = 0

    /**
     * "Downloaded music only" switched on while a song that is not downloaded plays: it is passed over
     * at once. Otherwise it would go on streaming (mpv and AVPlayer keep their open connection) or stop
     * only when its buffer runs out (Android).
     */
    private fun observeOfflineOnly() {
        coroutineScope.launch {
            AppNetwork.settings.map { it.offlineOnly }.distinctUntilChanged().collect { offline ->
                if (!offline) {
                    // Switched off: the next switch-on passes the playing song over again, even the
                    // entry it left last time (which the user may have resumed meanwhile).
                    passedOver = null
                    passOverStreak = 0
                    return@collect
                }
                val current = player.currentMediaItem ?: return@collect
                val currentId = current.mediaId.removePrefix(MERGING_DATA_TYPE.VIDEO)
                if (songRepository.getSongById(currentId).first()?.downloadState != DownloadState.STATE_DOWNLOADED) {
                    passOverNotDownloaded(currentId, current.rowId)
                }
            }
        }
    }

    /**
     * Downloaded music only: a track that is not downloaded is passed over, the way an explicit one is,
     * instead of failing to stream. At the end of the queue playback stops with a toast.
     */
    private fun passOverNotDownloaded(videoId: String, rowId: Long) {
        // A lookup can outlast its row, even when the next row is the same song.
        val current = player.currentMediaItem ?: return
        if (current.rowId != rowId || passedOver == rowId) return
        passedOver = rowId
        val counts = current.queueSource != QUEUED
        if (counts) passOverStreak++
        Logger.i(TAG, "Downloaded music only: passing over $videoId")
        if (player.hasNextMediaItem() && (!counts || passOverStreak < player.mediaItemCount)) {
            player.seekToNext()
        } else {
            passOverStreak = 0
            player.pause()
            showToast(ToastType.NotDownloaded)
        }
    }

    override fun onPlayerError(error: PlayerError) {
        // Downloaded music only: a track that is not downloaded fails because the app is offline on
        // purpose. It is passed over, not paused on or reported.
        val current = player.currentMediaItem
        if (AppNetwork.current.offlineOnly && current != null) {
            val currentId = current.mediaId.removePrefix(MERGING_DATA_TYPE.VIDEO)
            coroutineScope.launch {
                val stored = songRepository.getSongById(currentId).first()
                if (stored?.downloadState != DownloadState.STATE_DOWNLOADED) {
                    passOverNotDownloaded(currentId, current.rowId)
                } else {
                    reportPlayerError(error)
                }
            }
            return
        }
        reportPlayerError(error)
    }

    private fun reportPlayerError(error: PlayerError) {
        when (error.errorCode) {
            PlayerConstants.ERROR_CODE_TIMEOUT -> {
                Logger.e("Player Error", "onPlayerError (${error.errorCode}): ${error.message}")
//                if (isAppInForeground()) {
                showToast(ToastType.PlayerError(error.errorCodeName))
//                } else {
//                    Logger.w("Player Error", "App is not in foreground, skipping toast")
//                }
                player.pause()
            }

            else -> {
                Logger.e("Player Error", "onPlayerError (${error.errorCode}): ${error.message}")
                // The tier that gave this track its stream, as the info sheet shows it.
                val videoId = player.currentMediaItem?.mediaId?.removePrefix(MERGING_DATA_TYPE.VIDEO)
                pushPlayerError(error.copy(source = videoId?.let { streamRepository.getExtractSource(it) }))
//                if (isAppInForeground()) {
                showToast(ToastType.PlayerError(error.errorCodeName))
//                } else {
//                    Logger.w("Player Error", "App is not in foreground, skipping toast")
//                }
                player.pause()
            }
        }
    }

    override fun onShuffleModeEnabledChanged(
        shuffleModeEnabled: Boolean,
        list: List<GenericMediaItem>,
    ) {
        when (shuffleModeEnabled) {
            true -> {
                _controlState.value = _controlState.value.copy(isShuffle = true)
            }

            false -> {
                _controlState.value = _controlState.value.copy(isShuffle = false)
            }
        }
        queue.publish()
        updateNextPreviousTrackAvailability()
    }

    override fun onCrossfadeStateChanged(isCrossfading: Boolean) {
        _controlState.update {
            it.copy(isCrossfading = isCrossfading)
        }
        // teal.fm's short-track rule allows for a fade only when one really ran.
        if (isCrossfading) coroutineScope.launch { scrobbler.onCrossfadeStarted() }
        if (!isCrossfading) coroutineScope.launch { scrobbler.onCrossfadeEnded() }
        // A radio page lands 1–3 s after the transition that asked for it, which with crossfade on is
        // mid-fade, when the adapters refuse to trim. Posted, never run inline: this is called from
        // INSIDE the adapter, and what it asks for has to queue behind what the adapter posts itself.
        if (!isCrossfading) coroutineScope.launch {
            syncRecommended(loadMore = false)
            trimRadioHistoryIfNeeded()
        }
    }

    override fun onTimelineChanged(
        list: List<GenericMediaItem>,
        reason: String,
    ) {
        super.onTimelineChanged(list, reason)
        Logger.d(TAG, "onTimelineChanged: Reason: $reason, Items: ${list.size}")
        if (queue.loading == 0) queue.publish()
    }

    override fun onRepeatModeChanged(repeatMode: Int) {
        syncRecommended()
        updateNextPreviousTrackAvailability()
        when (repeatMode) {
            PlayerConstants.REPEAT_MODE_OFF -> {
                _controlState.value =
                    _controlState.value.copy(repeatState = RepeatState.None)
            }

            PlayerConstants.REPEAT_MODE_ONE -> {
                _controlState.value =
                    _controlState.value.copy(repeatState = RepeatState.One)
            }

            PlayerConstants.REPEAT_MODE_ALL -> {
                _controlState.value =
                    _controlState.value.copy(repeatState = RepeatState.All)
            }
        }
    }

    /**
     * Publishes exactly one state, and it matches the argument.
     *
     * It used to write three times in a row — Loading unconditionally, then maybe Ready, then
     * Loading again from stopBufferedUpdate. `_simpleMediaState` is a StateFlow collected from
     * another thread, so it conflates those writes and the UI only ever saw the last one: Loading
     * when buffering had just *finished*, Ready when it had just *started*. Both backwards. And
     * since the adapter calls this with `false` immediately after announcing STATE_READY, every
     * track start and every resume ended with the UI stuck showing a spinner.
     *
     * The old escape hatch also compared `bufferedPercentage * duration` (a 0–100 percent times
     * milliseconds) against `currentPosition` (milliseconds) — off by about a hundredfold, so it
     * was true almost always. Comparing the two positions directly is what it meant to say.
     */
    override fun onIsLoadingChanged(isLoading: Boolean) {
        Logger.d(
            TAG,
            "onIsLoadingChanged: $isLoading (buffered=${player.bufferedPosition}ms, " +
                "position=${player.currentPosition}ms, duration=${player.duration}ms)",
        )
        if (isLoading) {
            startBufferedUpdate()
            // Already holding more than the playhead needs: the stall is nominal, so do not put a
            // spinner over playback that is about to continue.
            if (player.bufferedPosition > player.currentPosition) {
                _simpleMediaState.value = SimpleMediaState.Ready(player.duration)
            } else {
                _simpleMediaState.value =
                    SimpleMediaState.Loading(player.bufferedPercentage, player.duration)
            }
        } else {
            stopBufferedUpdate()
            _simpleMediaState.value = SimpleMediaState.Ready(player.duration)
        }
    }

    /**
     * True from the moment a radio trim is asked for until the player answers it. Two requests in
     * flight would both be computed from the same untrimmed queue, and the second would pass every
     * guard in the adapter and cut again. An atomic rather than a plain flag so this mirrors the
     * Desktop handler, where Add to queue calls in from the UI thread while the player thread does
     * too; here both run on the main thread.
     */
    private val radioTrimInFlight = AtomicBoolean(false)

    /**
     * Asks the player to drop the oldest played tracks of a radio queue.
     *
     * A radio grows without end and everything that walks the queue gets more expensive with it
     * (#2504). A playlist or album is only trimmed once endless queue has carried it past the list
     * the user picked, at which point it is re-typed as radio; see [RadioQueueTrim.appliesTo] for
     * why the type alone does not decide it.
     *
     * Nothing is asked unless the player's list and [queueData] are aligned. The player's timeline
     * publishes the resulting queue if it accepts the trim.
     */
    private fun trimRadioHistoryIfNeeded() {
        if (radioTrimInFlight.get()) return
        val data = queueData.value.data
        if (!RadioQueueTrim.appliesTo(data.playlistType, data.playlistId)) return
        // Shuffle splits the two index spaces: `currentMediaItemIndex` and the indices
        // `removeMediaItems` takes both count the player's UNSHUFFLED playlist, while the timeline
        // and `listTracks` are in shuffled order. The oldest-played tracks are then not a range in
        // the playlist at all, so trimming by index there would delete upcoming tracks. Radio with
        // shuffle on simply keeps its full history.
        if (player.shuffleModeEnabled) return
        val listTracks = data.listTracks
        val playerItems = player.getCurrentMediaTimeLine()
        if (playerItems.size != listTracks.size) return
        val drop = RadioQueueTrim.countToDropFromFront(player.currentMediaItemIndex, listTracks.size)
        if (drop <= 0) return
        if ((0 until drop).any { playerItems[it].rowId != listTracks[it].rowId }) return
        if (!radioTrimInFlight.compareAndSet(false, true)) return
        Logger.d(TAG, "Radio trim requested: dropping $drop of ${listTracks.size}")
        player.removeMediaItems(0, drop) { removedIds ->
            radioTrimInFlight.set(false)
            if (removedIds.isNotEmpty()) Logger.d(TAG, "Trimmed radio history: dropped ${removedIds.size}")
        }
    }

    /**
     * Initialize macOS Now Playing Center and Remote Command Center
     */
    private fun initializeMacOSMediaIntegration() {
        macOSMediaIntegration?.let { integration ->
            if (integration.initialize()) {
                integration.setRemoteCommandListener(
                    object : MacOSRemoteCommandListener {
                        override fun onPlay() {
                            Logger.d(TAG, "macOS Remote: Play")
                            coroutineScope.launch {
                                onPlayerEvent(PlayerEvent.PlayPause)
                            }
                        }

                        override fun onPause() {
                            Logger.d(TAG, "macOS Remote: Pause")
                            coroutineScope.launch {
                                onPlayerEvent(PlayerEvent.PlayPause)
                            }
                        }

                        override fun onTogglePlayPause() {
                            Logger.d(TAG, "macOS Remote: Toggle Play/Pause")
                            coroutineScope.launch {
                                onPlayerEvent(PlayerEvent.PlayPause)
                            }
                        }

                        override fun onStop() {
                            Logger.d(TAG, "macOS Remote: Stop")
                            coroutineScope.launch {
                                onPlayerEvent(PlayerEvent.Stop)
                            }
                        }

                        override fun onNextTrack() {
                            Logger.d(TAG, "macOS Remote: Next Track")
                            coroutineScope.launch {
                                onPlayerEvent(PlayerEvent.Next)
                            }
                        }

                        override fun onPreviousTrack() {
                            Logger.d(TAG, "macOS Remote: Previous Track")
                            coroutineScope.launch {
                                onPlayerEvent(PlayerEvent.Previous)
                            }
                        }

                        override fun onSeekForward() {
                            Logger.d(TAG, "macOS Remote: Seek Forward")
                            coroutineScope.launch {
                                onPlayerEvent(PlayerEvent.Forward)
                            }
                        }

                        override fun onSeekBackward() {
                            Logger.d(TAG, "macOS Remote: Seek Backward")
                            coroutineScope.launch {
                                onPlayerEvent(PlayerEvent.Backward)
                            }
                        }

                        override fun onChangePlaybackPosition(positionSeconds: Double) {
                            Logger.d(TAG, "macOS Remote: Seek to ${positionSeconds}s")
                            coroutineScope.launch {
                                player.seekTo((positionSeconds * 1000).toLong())
                                // Mirrors the Forward/Backward RPC refresh: a scrub moves the
                                // position, so Discord's client-side timestamps need refreshing too.
                                if (controlState.value.isPlaying) {
                                    nowPlayingState.value.songEntity?.let { updateDiscordRpc(it) }
                                }
                            }
                        }
                    },
                )
                Logger.d(TAG, "macOS media integration initialized successfully")
            }
        }
    }
    // ========== macOS Now Playing Integration ==========

    /**
     * Update macOS Now Playing info with current media item
     */
    private fun updateMacOSNowPlayingInfo(songEntity: SongEntity) {
        macOSMediaIntegration?.updateNowPlayingInfo(
            NowPlayingInfo(
                title = songEntity.title,
                artist = songEntity.artistName?.connectArtists() ?: "Unknown Artist",
                album = songEntity.albumName ?: "",
                durationSeconds = getPlayerDuration() / 1000.0,
                elapsedTimeSeconds = player.contentPosition / 1000.0,
                playbackRate = 1.0,
                artworkUrl = songEntity.thumbnails,
                queueIndex = player.currentMediaItemIndex,
                queueCount = queueData.value.data.listTracks.size,
            ),
        )

        // Update remote command buttons enabled state
        updateMacOSCommandsEnabled()

        // Load artwork asynchronously
        val artworkUrl = songEntity.thumbnails
        if (!artworkUrl.isNullOrEmpty()) {
            coroutineScope.launch {
                artwork.awaitReady()
                macOSMediaIntegration?.loadAndSetArtwork(artworkUrl, artwork.storedPath(artworkUrl))
            }
        }
    }

    /**
     * Update macOS Now Playing playback state
     */
    private fun updateMacOSPlaybackState(isPlaying: Boolean) {
        macOSMediaIntegration?.updatePlaybackState(isPlaying)
    }

    /**
     * Update macOS remote command buttons enabled state
     */
    private fun updateMacOSCommandsEnabled() {
        val hasNext = _controlState.value.isNextAvailable
        val hasPrevious = _controlState.value.isPreviousAvailable
        val canSeek = getPlayerDuration() > 0
        macOSMediaIntegration?.updateCommandsEnabled(
            hasNext = hasNext,
            hasPrevious = hasPrevious,
            canSeek = canSeek,
        )
    }

    /**
     * Update macOS Now Playing elapsed time (called periodically)
     */
    private fun updateMacOSElapsedTime() {
        macOSMediaIntegration?.updateElapsedTime(player.currentPosition / 1000.0, 1.0)
    }

    /**
     * Clear macOS Now Playing info
     */
    private fun clearMacOSNowPlayingInfo() {
        macOSMediaIntegration?.clearNowPlayingInfo()
    }
}
