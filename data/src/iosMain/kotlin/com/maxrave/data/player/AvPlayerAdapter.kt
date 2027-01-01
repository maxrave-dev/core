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

@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package com.maxrave.data.player

import com.maxrave.domain.mediaservice.player.RemoteKind
import com.maxrave.domain.mediaservice.player.toRemoteMedia
import com.maxrave.domain.mediaservice.player.RemoteOutputs
import com.maxrave.domain.mediaservice.player.RemoteRenderer
import com.maxrave.domain.mediaservice.player.RemoteStatus
import kotlinx.coroutines.flow.collectLatest
import com.maxrave.data.io.fileSystem
import com.maxrave.data.player.dsp.BiquadFilter
import com.maxrave.data.player.engine.AudioByteSource
import com.maxrave.data.player.engine.AudioEngineHost
import com.maxrave.data.player.engine.ENGINE_SAMPLE_RATE
import com.maxrave.data.player.engine.EngineDeck
import com.maxrave.data.player.engine.FileByteSource
import com.maxrave.data.player.engine.HeardLevels
import com.maxrave.domain.data.player.*
import com.maxrave.domain.extension.isVideo
import com.maxrave.data.network.isOnMeteredNetwork
import com.maxrave.domain.manager.DataStoreManager
import com.maxrave.domain.manager.NetworkPrefs
import com.maxrave.domain.mediaservice.automix.BeatLock
import com.maxrave.domain.mediaservice.automix.TransitionPlan
import com.maxrave.domain.mediaservice.handler.QueueRules
import com.maxrave.domain.mediaservice.player.MediaPlayerInterface
import com.maxrave.domain.mediaservice.player.MediaPlayerListener
import com.maxrave.domain.mediaservice.player.QueueEdit
import com.maxrave.domain.mediaservice.player.QueueState
import com.maxrave.domain.repository.StreamRepository
import com.maxrave.logger.Logger
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.firstOrNull
import platform.AVFoundation.*
import platform.AVFAudio.*
import platform.CoreMedia.*
import platform.Foundation.*
import platform.UIKit.UIDevice
import platform.darwin.NSObjectProtocol
import okio.Path.Companion.toPath
import kotlin.coroutines.resume
import kotlin.math.abs
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.time.TimeSource
import com.maxrave.common.ITAG
import com.maxrave.common.MERGING_DATA_TYPE

/**
 * The iOS player. Songs play through AVAudioEngine: two [EngineDeck]s, so a crossfade runs both at once,
 * each decoding the AAC from [IosAudioCache] (or a download) into its own source node, through
 * [TrackAudioProcessor] for the equalizer, delay, reverb, 8D and normalisation, then an
 * AVAudioUnitTimePitch for speed and pitch. AVPlayer restarted its audio for every rate change, a hole of
 * ~0.2 s on each step of an AutoMix tempo ramp; the time-pitch unit takes a new rate with no gap.
 *
 * Video, and audio YouTube only offers as HLS, play through one AVPlayer, the effects in its audio tap.
 *
 * All queue and player mutations are serialized on the main dispatcher.
 */
class AvPlayerAdapter internal constructor(
    private val dataStore: DataStoreManager,
    private val streams: StreamRepository,
    private val cache: IosAudioCache,
) : MediaPlayerInterface {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    // Per track, as Android and Desktop count it: a new track starts again from 0.
    private var retryVideoId: String? = null
    private var retryCount = 0
    private val audioSettings = IosAudioSettings()
    private val heardLevels = HeardLevels()
    private val engineDecks = listOf(EngineDeck(audioSettings, heardLevels), EngineDeck(audioSettings, heardLevels))
    private val host = AudioEngineHost(engineDecks)
    private var deckIndex = 0
    private val currentDeck get() = engineDecks[deckIndex]
    private val otherDeck get() = engineDecks[1 - deckIndex]

    /** Video, and audio only offered as HLS. */
    private val videoPlayer = AVPlayer()
    private var videoProcessor: TrackAudioProcessor? = null
    private var videoMediaId: String? = null

    /** The player a video view shows. */
    val currentPlayer: StateFlow<AVPlayer> = MutableStateFlow(videoPlayer).asStateFlow()
    val nativePlayer: AVPlayer get() = videoPlayer

    /** What the current track plays through; NONE while it loads. */
    private enum class Backend { NONE, ENGINE, VIDEO }

    private var backend = Backend.NONE
    private val autoMix = IosAutoMix(streams, scope) { id -> cache.analysis(id, downloadedAudio(id))?.structure }
    private val items = mutableListOf<GenericMediaItem>()
    private val order = mutableListOf<Int>()
    private var crossfadeFrom: GenericMediaItem? = null
    private val listeners = mutableSetOf<MediaPlayerListener>()
    private var index = -1
    private var loadJob: Job? = null
    private var generation = 0L
    private var pendingSeekPosition = 0L
    private var watchVideoEnabled = false
    private var released = false
    private var lastPlaying = false
    private var resumeAfterInterruption = false
    // Set once the session is active, cleared when iOS takes it away: activating it again on every
    // play blocks the main thread inside AVAudioSession for nothing.
    private var audioSessionActive = false
    // onIsLoadingChanged, reported the way MpvPlayerAdapter and CrossfadeExoPlayerAdapter report it.
    private var loading = false
    private var state = PlayerConstants.STATE_IDLE
    private val notifications = NSNotificationCenter.defaultCenter
    private val observers = mutableListOf<NSObjectProtocol>()
    private val outputs = MutableStateFlow<List<AudioOutput>>(emptyList())
    private val activeOutputFlow = MutableStateFlow<AudioOutput?>(null)
    private val eightDAvailableFlow = MutableStateFlow(true)

    // Crossfade
    private var crossfadeEnabled = false
    private var crossfadeDurationMs = 5_000
    private var djCrossfadeEnabled = false
    private var skipCrossfadeInAlbum = false
    private var crossfadeJob: Job? = null
    private var fadingDeck: EngineDeck? = null
    // The load a crossfade could not be set up for (next track unavailable or never ready): that
    // transition stays plain instead of retrying, and fetching the stream again, every tick.
    private var crossfadeGaveUpGeneration = -1L
    private val metaRequested = mutableSetOf<String>()

    private var normalizeEnabled = false
    private var lastSilenceSeekAt = 0L
    private val analysisAskedAt = mutableMapOf<String, TimeSource.Monotonic.ValueTimeMark>()

    // Cast: while a receiver (Google Cast, DLNA, Sonos, FCast) is connected the queue plays there and the
    // local decks stay idle. Followed from RemoteOutputs.active, the one place that says which one.
    private var remote: RemoteRenderer? = null
    private val remoteActive get() = remote != null
    private var remoteEndHandled = false
    private var remoteStatusAt = TimeSource.Monotonic.markNow()

    // The receiver's last confirmed position, or where the track was handed over until it reports one:
    // a receiver that refuses the track (no AAC stream) hands it back where it was, not at 0.
    private var remotePositionMs = 0L

    // While a track is being handed over, the receiver's status still describes the one before.
    private var remoteLoading = false

    // Set while playWhenReady follows Play or Pause pressed on the receiver itself.
    private var syncingFromRemote = false

    init {
        videoPlayer.automaticallyWaitsToMinimizeStalling = true
        // AirPlay as an audio route, streamed from here: the tap (EQ, 8D) only runs on-device.
        videoPlayer.allowsExternalPlayback = false
        // A player whose video is on screen is paused by default when the app leaves it (screen locked,
        // another app opened). This one also carries the sound, which goes on as on Android.
        videoPlayer.audiovisualBackgroundPlaybackPolicy = AVPlayerAudiovisualBackgroundPlaybackPolicyContinuesIfPossible
        host.onConfigurationChange = {
            publishOutputs()
            // iOS stopped the engine for a new route or sample rate. A moment later, so that a pause for
            // the headphones coming out (a route change of its own) lands first and nothing reaches the speaker.
            scope.launch {
                delay(CONFIGURATION_SETTLE_MS)
                if (backend == Backend.ENGINE && playWhenReady) applyPlayback()
            }
        }
        scope.launch {
            dataStore.watchVideoInsteadOfPlayingAudio.collect { preference ->
                val enabled = preference == DataStoreManager.TRUE
                val changed = enabled != watchVideoEnabled
                watchVideoEnabled = enabled
                if (changed && currentMediaItem?.isVideo() == true) load(currentPosition)
            }
        }
        scope.launch { dataStore.crossfadeEnabled.collect { crossfadeEnabled = it == DataStoreManager.TRUE } }
        scope.launch { dataStore.crossfadeDuration.collect { crossfadeDurationMs = it } }
        scope.launch { dataStore.crossfadeDjMode.collect { djCrossfadeEnabled = it == DataStoreManager.TRUE } }
        scope.launch { dataStore.crossfadeSkipAlbum.collect { skipCrossfadeInAlbum = it == DataStoreManager.TRUE } }
        scope.launch { dataStore.skipSilent.collect { skipSilenceEnabled = it == DataStoreManager.TRUE } }
        scope.launch {
            RemoteOutputs.active.collectLatest { renderer ->
                when {
                    renderer != null && renderer !== remote -> {
                        if (remote != null) leaveRemote()
                        enterRemote(renderer)
                    }
                    renderer == null && remote != null -> leaveRemote()
                }
                renderer?.status?.collect { status -> onRemoteStatus(renderer, status) }
            }
        }
        scope.launch {
            dataStore.normalizeVolume.collect {
                normalizeEnabled = it == DataStoreManager.TRUE
                engineDecks.forEach { deck -> applyNormalization(deck.processor, deck.mediaId) }
                applyNormalization(videoProcessor, videoMediaId)
            }
        }
        observers += notifications.addObserverForName(AVPlayerItemDidPlayToEndTimeNotification, null,
            NSOperationQueue.mainQueue) { notification ->
            if (backend == Backend.VIDEO && notification?.`object` == videoPlayer.currentItem) onTrackEnded()
        }
        observers += notifications.addObserverForName(AVAudioSessionInterruptionNotification, null,
            NSOperationQueue.mainQueue) { notification ->
            val type = (notification?.userInfo?.get(AVAudioSessionInterruptionTypeKey) as? NSNumber)?.unsignedLongValue
            if (type == AVAudioSessionInterruptionTypeBegan) {
                // Pause for real, so the UI and the next Play agree with what is heard: an app that
                // takes the session for good (Apple Music) never sends the matching "ended".
                audioSessionActive = false
                resumeAfterInterruption = playWhenReady
                playWhenReady = false
            } else {
                val options = (notification?.userInfo?.get(AVAudioSessionInterruptionOptionKey) as? NSNumber)?.unsignedLongValue ?: 0uL
                val resume = resumeAfterInterruption && options and AVAudioSessionInterruptionOptionShouldResume != 0uL
                resumeAfterInterruption = false
                if (resume) playWhenReady = true
            }
        }
        observers += notifications.addObserverForName(AVAudioSessionRouteChangeNotification, null,
            NSOperationQueue.mainQueue) { notification ->
            val reason = (notification?.userInfo?.get(AVAudioSessionRouteChangeReasonKey) as? NSNumber)?.unsignedLongValue
            publishOutputs()
            if (reason == AVAudioSessionRouteChangeReasonOldDeviceUnavailable) pause()
        }
        observers += notifications.addObserverForName(AVAudioSessionMediaServicesWereResetNotification, null,
            NSOperationQueue.mainQueue) {
            // Every audio object is gone, the engine's nodes included.
            audioSessionActive = false
            host.rebuild()
            if (backend == Backend.ENGINE && playWhenReady) applyPlayback()
        }
        publishOutputs()
        scope.launch {
            while (isActive) {
                tick()
                delay(TICK_MS)
            }
        }
    }

    /** Status, taps, the playing flag, skip silence and the crossfade trigger, every [TICK_MS]. */
    private fun tick() {
        if (remoteActive) {
            val playing = isPlaying
            if (playing != lastPlaying) {
                lastPlaying = playing
                listeners.toList().forEach { it.onIsPlayingChanged(playing) }
            }
            return
        }
        when (backend) {
            Backend.ENGINE -> {
                val deck = currentDeck
                val failure = deck.failure
                if (failure != null && state != PlayerConstants.STATE_IDLE) {
                    failOrRetry(failure)
                } else if (state == PlayerConstants.STATE_READY) {
                    // A stall mid-track: the engine wants frames the network has not brought yet.
                    setLoading(playWhenReady && deck.starved)
                    if (deck.finished) onTrackEnded()
                }
            }
            Backend.VIDEO -> {
                val item = videoPlayer.currentItem
                when (item?.status) {
                    AVPlayerItemStatusReadyToPlay -> if (state == PlayerConstants.STATE_BUFFERING) {
                        setState(PlayerConstants.STATE_READY)
                        setLoading(false)
                        prefetchNext()
                        applyPlayback()
                    }
                    AVPlayerItemStatusFailed -> if (state != PlayerConstants.STATE_IDLE) {
                        failOrRetry(item.error?.localizedDescription ?: "Unable to play this stream")
                    }
                }
                // A stall mid-track: AVPlayer wants to play but is waiting for data.
                if (state == PlayerConstants.STATE_READY) {
                    setLoading(playWhenReady && videoPlayer.timeControlStatus == AVPlayerTimeControlStatusWaitingToPlayAtSpecifiedRate)
                }
            }
            Backend.NONE -> Unit
        }
        val playing = isPlaying
        if (playing != lastPlaying) {
            lastPlaying = playing
            audioSettings.orbit.setPlaying(playing)
            listeners.toList().forEach { it.onIsPlayingChanged(playing) }
        }
        if (playing) {
            skipSilenceIfNeeded()
            checkCrossfade()
        }
    }

    /** The current track played to its end. */
    private fun onTrackEnded() {
        when {
            repeatMode == PlayerConstants.REPEAT_MODE_ONE -> {
                // The track is already here (and cached): loop it in place and report it the way ExoPlayer does.
                pendingSeekPosition = 0
                if (backend == Backend.ENGINE) currentDeck.seek(0) else videoPlayer.seekToTime(CMTimeMakeWithSeconds(0.0, 1000))
                listeners.toList().forEach {
                    it.onMediaItemTransition(currentMediaItem, PlayerConstants.MEDIA_ITEM_TRANSITION_REASON_REPEAT)
                }
                applyPlayback()
            }
            hasNextMediaItem() -> next(PlayerConstants.MEDIA_ITEM_TRANSITION_REASON_AUTO)
            else -> { playWhenReady = false; setState(PlayerConstants.STATE_ENDED) }
        }
    }

    private fun mutate(block: () -> Unit) {
        if (released) return
        // Nested coroutine launches can defer even on Main.immediate. Execute directly on
        // the main thread so clear/add/seek/play and their backing fields keep call order.
        if (NSThread.isMainThread) block()
        else scope.launch { if (!released) block() }
    }
    private fun setState(value: Int) {
        if (state == value) return
        state = value
        listeners.toList().forEach { it.onPlaybackStateChanged(value) }
    }
    private fun setLoading(value: Boolean) {
        if (loading == value) return
        loading = value
        listeners.toList().forEach { it.onIsLoadingChanged(value) }
    }
    /**
     * A track that could not be loaded or read: loaded again from where it stopped, twice per track,
     * then reported. The retry Android (`CrossfadeExoPlayerAdapter`) and Desktop (`MpvPlayerAdapter`)
     * make on a source error, `maxRetryCount = 2` like theirs, with the stored format invalidated as
     * they do. Loading again asks for fresh links, which runs the extractor's tiers once more.
     */
    private fun failOrRetry(message: String) {
        val videoId = currentMediaItem?.mediaId
        if (videoId != null) {
            if (retryVideoId != videoId) {
                retryVideoId = videoId
                retryCount = 0
            }
            if (retryCount < MAX_RETRY_COUNT) {
                retryCount++
                Logger.w(TAG, "Retrying playback (attempt $retryCount/$MAX_RETRY_COUNT) for $videoId: $message")
                val resumePosition = currentPosition.coerceAtLeast(0)
                // iOS resolves a fresh link on every load and never plays the stored one, so the
                // invalidation can run beside the reload; it only keeps the stored row honest.
                scope.launch(Dispatchers.IO) {
                    runCatching {
                        streams.invalidateFormat(videoId)
                        streams.invalidateFormat("${MERGING_DATA_TYPE.VIDEO}$videoId")
                    }
                }
                load(resumePosition)
                return
            }
        }
        fail(message)
    }

    private fun fail(message: String) {
        engineDecks.forEach { it.playing = false }
        host.pause()
        videoPlayer.pause()
        setLoading(false)
        setState(PlayerConstants.STATE_IDLE)
        listeners.toList().forEach { it.onPlayerError(PlayerError(2000, "AVPLAYER_ERROR", message)) }
    }
    private fun activateAudio(): Boolean {
        if (audioSessionActive) return true
        val audio = AVAudioSession.sharedInstance()
        audioSessionActive = audio.setCategory(AVAudioSessionCategoryPlayback, error = null) && audio.setActive(true, error = null)
        if (audioSessionActive) publishOutputs()
        return audioSessionActive
    }
    private fun applyPlayback() {
        if (remoteActive) {
            // Following what the receiver itself did: nothing to send back.
            if (syncingFromRemote) return
            val renderer = remote
            val play = playWhenReady
            scope.launch { runCatching { if (play) renderer?.play() else renderer?.pause() } }
            return
        }
        if (playWhenReady) {
            if (!activateAudio()) {
                fail("Unable to activate the audio session")
                return
            }
            when (backend) {
                Backend.ENGINE -> startEngineDeck()
                Backend.VIDEO -> {
                    videoProcessor?.markStarted()
                    videoPlayer.playImmediatelyAtRate(playbackParameters.speed)
                }
                Backend.NONE -> Unit
            }
        } else {
            // Pausing mid-fade lands on the incoming track, as Android and Desktop do; a next track
            // still being prepared is dropped.
            abortCrossfade()
            pauseEngine()
            videoPlayer.pause()
        }
    }

    /** Plays the current deck from where it stands; one still loading starts when [load] has it ready. */
    private fun startEngineDeck() {
        if (state != PlayerConstants.STATE_READY) return
        if (!host.start()) {
            fail("Unable to start the audio output")
            return
        }
        val deck = currentDeck
        if (!deck.playing) {
            deck.processor?.markStarted()
            deck.playing = true
        }
    }

    /**
     * Holds the decks where they are. AirPlay and Bluetooth hold up to seconds of audio past what was heard,
     * which a pause throws away, so the deck then starts over from what was heard.
     */
    private fun pauseEngine() {
        val deck = currentDeck
        val rewindTo =
            currentPosition.takeIf {
                backend == Backend.ENGINE && deck.playing && !deck.finished && host.outputLatencySeconds > PAUSE_REWIND_LATENCY_S
            }
        engineDecks.forEach { it.playing = false }
        host.pause()
        rewindTo?.let { deck.seek(it) }
    }

    private fun applyVolumes() {
        val level = volume * sleepFadeFactor
        host.volume = level
        videoPlayer.volume = level
    }

    /** The user's speed and pitch on every deck but the one a crossfade is ramping. */
    private fun applyTempo() {
        engineDecks.forEach { if (it !== fadingDeck) it.setTempo(playbackParameters.speed, playbackParameters.pitch) }
    }

    private fun newEngineProcessor() =
        TrackAudioProcessor(audioSettings, shiftsPitch = false).also { it.configure(ENGINE_SAMPLE_RATE, EngineDeck.MAX_RENDER_FRAMES) }

    private fun downloadedAudio(videoId: String) = audioDownloadPath(videoId).takeIf { fileSystem().exists(it) }

    /** Where a track plays from. */
    private sealed interface PlaybackSource {
        /** AAC the engine reads, and what AVPlayer plays instead when the engine cannot read it. */
        class Engine(
            val bytes: AudioByteSource,
            val fallback: NSURL,
        ) : PlaybackSource

        class Video(
            val item: AVPlayerItem,
        ) : PlaybackSource
    }

    /**
     * Where [media] plays from: a download from disk, a song from the cache (filling it as it plays),
     * video and live from their HLS URL.
     */
    private suspend fun openSource(
        media: GenericMediaItem,
        wantsVideo: Boolean,
    ): PlaybackSource {
        val id = media.mediaId
        if (wantsVideo) {
            IosVideoDownloads.localUrl(id)?.let { return PlaybackSource.Video(AVPlayerItem.playerItemWithURL(it)) }
        }
        downloadedAudio(id)?.let { return PlaybackSource.Engine(FileByteSource(it), NSURL.fileURLWithPath(it.toString())) }
        if (!wantsVideo) {
            cache.completeFile(id)?.let { return PlaybackSource.Engine(cache.openReader(id, null), NSURL.fileURLWithPath(it.toString())) }
        }
        val audio =
            if (wantsVideo) {
                null
            } else {
                withContext(Dispatchers.IO) {
                    // A track partly cached keeps the quality its bytes were stored in, whatever the network is now.
                    val keepItag = cache.partialItag(id)?.takeIf { it !in ITAG.VIDEO }
                    streams.getStream(dataStore, id, false, false, audioMimeType = "audio/mp4", keepItag = keepItag).filterNotNull().firstOrNull()
                }
            }
        if (audio != null && !audio.contains(".m3u8")) {
            // The engine reads through the app's own session; the URL is only for AVPlayer's fallback,
            // so it goes through IosStreamRelay like every URL AVPlayer opens.
            val url = NSURL.URLWithString(IosStreamRelay.wrap(audio)) ?: error("Invalid stream URL")
            return PlaybackSource.Engine(cache.openReader(id, audio), url)
        }
        // HLS combines audio/video in a format AVFoundation can decode without the separate
        // WebM/Opus demuxing used by the Android and desktop engines.
        val muxed =
            audio ?: withContext(Dispatchers.IO) {
                streams.getStream(dataStore, id, false, wantsVideo, muxed = true).filterNotNull().firstOrNull()
            }
        val url = muxed?.let { NSURL.URLWithString(IosStreamRelay.wrap(it)) } ?: error("No playable stream was returned")
        val item = AVPlayerItem.playerItemWithURL(url)
        if (wantsVideo) {
            // The HLS playlist lists every resolution and AVPlayer picks among them, so the Media quality
            // choice for this network is applied as its ceiling.
            val label =
                dataStore.getString(NetworkPrefs.MOBILE_VIDEO_QUALITY).first()?.takeIf { isOnMeteredNetwork() && it.isNotEmpty() }
                    ?: dataStore.videoQuality.first()
            videoSquare(label)?.let { item.preferredMaximumResolution = it }
        }
        return PlaybackSource.Video(item)
    }

    /** What AVPlayer plays when the engine cannot read [source]; a file gets the duration repair AVFoundation needs. */
    private fun fallbackItem(source: PlaybackSource.Engine): AVPlayerItem {
        if (source.fallback.scheme == "file") source.fallback.path?.let { repairFragmentedDurations(it.toPath()) }
        return AVPlayerItem.playerItemWithURL(source.fallback)
    }

    /** Loads [source] on the current deck; false when the engine cannot read it. */
    private suspend fun loadEngine(
        source: PlaybackSource.Engine,
        mediaId: String,
    ): Boolean {
        val deck = currentDeck
        val processor = newEngineProcessor()
        val loadedAt = pendingSeekPosition
        try {
            deck.load(source.bytes, mediaId, loadedAt, processor)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            Logger.w(TAG, "The engine cannot play $mediaId (${error.message}); AVPlayer plays it instead")
            deck.stop()
            return false
        }
        // A seek while it loaded.
        if (pendingSeekPosition != loadedAt) deck.seek(pendingSeekPosition)
        applyNormalization(processor, mediaId)
        applyTempo()
        return true
    }

    /**
     * Gives the video player a processor for [item], its tap already on the item's audio track when the
     * item reaches the player. Added once the item was playing, the tap rebuilt its audio chain and cut the
     * sound for ~0.1 s at the start of every track. HLS has no audio track to tap and plays without effects.
     */
    private suspend fun prepareVideo(
        item: AVPlayerItem,
        mediaId: String,
    ) {
        item.audioTimePitchAlgorithm = AVAudioTimePitchAlgorithmSpectral
        val processor = TrackAudioProcessor(audioSettings, shiftsPitch = true)
        val tapped = audioTrackOf(item)?.let { attachAudioTap(item, it, processor) } == true
        // Info, so it reaches the log file: whether EQ and effects can act on this track.
        Logger.i(TAG, "Audio tap for $mediaId: ${if (tapped) "attached" else "no tappable audio track"}")
        videoProcessor = processor.takeIf { tapped }
        videoMediaId = mediaId
        applyNormalization(videoProcessor, mediaId)
    }

    /** The audio track of [item]'s asset once AVFoundation has read it; null for HLS, which lists none. */
    private suspend fun audioTrackOf(item: AVPlayerItem): AVAssetTrack? =
        withTimeoutOrNull(READY_TIMEOUT_MS) {
            suspendCancellableCoroutine<AVAssetTrack?> { continuation ->
                item.asset.loadTracksWithMediaType(AVMediaTypeAudio) { tracks, _ ->
                    continuation.resume(tracks?.firstOrNull() as? AVAssetTrack)
                }
            }
        }

    private fun stopVideo() {
        videoPlayer.pause()
        videoPlayer.replaceCurrentItemWithPlayerItem(null)
        videoProcessor = null
        videoMediaId = null
    }

    private fun load(position: Long = 0) {
        if (remoteActive) {
            remoteLoad(position)
            return
        }
        loadJob?.cancel()
        abortCrossfade()
        val request = ++generation
        pendingSeekPosition = position.coerceAtLeast(0)
        val media = currentMediaItem ?: return
        val wantsVideo = watchVideoEnabled && media.isVideo()
        currentDeck.stop()
        // Idle until the track is ready: a running engine renders silence for nothing.
        host.pause()
        stopVideo()
        backend = Backend.NONE
        setState(PlayerConstants.STATE_BUFFERING)
        setLoading(true)
        loadJob = scope.launch {
            try {
                val source = openSource(media, wantsVideo)
                if (request != generation) {
                    (source as? PlaybackSource.Engine)?.bytes?.close()
                    return@launch
                }
                val item =
                    when (source) {
                        is PlaybackSource.Engine -> if (loadEngine(source, media.mediaId)) null else fallbackItem(source)
                        is PlaybackSource.Video -> source.item
                    }
                if (request != generation) return@launch
                if (item == null) {
                    backend = Backend.ENGINE
                    setState(PlayerConstants.STATE_READY)
                    setLoading(false)
                    prefetchNext()
                    applyPlayback()
                    return@launch
                }
                prepareVideo(item, media.mediaId)
                if (request != generation) return@launch
                videoPlayer.replaceCurrentItemWithPlayerItem(item)
                backend = Backend.VIDEO
                if (pendingSeekPosition > 0) videoPlayer.seekToTime(CMTimeMakeWithSeconds(pendingSeekPosition / 1000.0, 1000))
                applyPlayback()
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (error: Exception) { if (request == generation) failOrRetry(error.message ?: "Playback failed") }
        }
    }

    /**
     * Skip silence and the lyrics pulse read a track's analysis. Decoding a whole track is heavy, so it
     * happens only once one of them is on and asks, and at most every [ANALYSIS_RETRY_MS] per track.
     */
    private fun requestAnalysis(id: String) {
        if (analysisAskedAt[id]?.let { it.elapsedNow().inWholeMilliseconds < ANALYSIS_RETRY_MS } == true) return
        analysisAskedAt[id] = TimeSource.Monotonic.markNow()
        scope.launch(Dispatchers.Default) { cache.analysis(id, downloadedAudio(id)) }
    }

    private fun prefetchNext() {
        val next = nextIndexOrNull()?.let(items::getOrNull) ?: return
        if (next.isVideo() && watchVideoEnabled) return
        if (LiveStreamRegistry.isLive(next.mediaId) || downloadedAudio(next.mediaId) != null) return
        if (cache.completeFile(next.mediaId) != null) return
        scope.launch(Dispatchers.IO) {
            // A prefetch already part way keeps its quality, as playback does: the cache goes on from
            // where it stopped, so the new link must be the same stream.
            val keepItag = cache.partialItag(next.mediaId)?.takeIf { it !in ITAG.VIDEO }
            val url = streams.getStream(dataStore, next.mediaId, false, false, audioMimeType = "audio/mp4", keepItag = keepItag).filterNotNull().firstOrNull()
            if (url != null && !url.contains(".m3u8")) cache.prefetch(next.mediaId, url)
        }
    }

    private fun applyNormalization(
        processor: TrackAudioProcessor?,
        id: String?,
    ) {
        processor ?: return
        id ?: return
        if (!normalizeEnabled) {
            processor.normalizeGain = 1f
            return
        }
        scope.launch {
            val loudness = streams.getNewFormat(id).firstOrNull()?.loudnessDb ?: return@launch
            // Same target as Android's LoudnessEnhancer gain (0 dB minus the track's loudness), capped
            // at +6 dB of boost; the tap soft-limits whatever that pushes past full scale.
            processor.normalizeGain = 10f.pow(-loudness / 20f).coerceIn(0.1f, 2f)
        }
    }

    // ---------- Cast ----------

    private fun onRemoteStatus(
        renderer: RemoteRenderer,
        status: RemoteStatus,
    ) {
        if (remote !== renderer || remoteLoading || status.error != null) return
        if (renderer.kind.isLan && state == PlayerConstants.STATE_ENDED && remoteEndHandled) return
        remoteStatusAt = TimeSource.Monotonic.markNow()
        remotePositionMs = status.positionMs
        // Play or Pause pressed on a LAN receiver becomes the queue's own wish, so the next track
        // starts the same way. Not on the end report: the queue moves on playing.
        if (renderer.kind.isLan && !status.buffering && !status.finished && playWhenReady != status.playing) {
            syncingFromRemote = true
            playWhenReady = status.playing
            syncingFromRemote = false
        }
        setState(if (status.buffering) PlayerConstants.STATE_BUFFERING else PlayerConstants.STATE_READY)
        setLoading(status.buffering)
        if (status.finished && !remoteEndHandled) {
            remoteEndHandled = true
            when {
                repeatMode == PlayerConstants.REPEAT_MODE_ONE -> remoteLoad(0)
                hasNextMediaItem() -> next(PlayerConstants.MEDIA_ITEM_TRANSITION_REASON_AUTO)
                else -> { playWhenReady = false; setState(PlayerConstants.STATE_ENDED) }
            }
        }
    }

    private fun enterRemote(renderer: RemoteRenderer) {
        val position = currentPosition
        abortCrossfade()
        engineDecks.forEach { it.playing = false }
        host.pause()
        videoPlayer.pause()
        remote = renderer
        listeners.toList().forEach { it.onCastStateChanged(GenericCastState(isRemote = true, deviceName = renderer.name)) }
        if (currentMediaItem != null) remoteLoad(position)
    }

    private fun leaveRemote() {
        val handBackPaused = RemoteOutputs.handBackPaused
        RemoteOutputs.handBackPaused = false
        val position = currentPosition
        val left = remote
        val remoteLoadingAtLeave = remoteLoading
        val resumeLocalOnError = !handBackPaused && left?.resumeLocalOnError == true
        remote = null
        remoteLoading = false
        loadJob?.cancel()
        listeners.toList().forEach { it.onCastStateChanged(GenericCastState.NOT_CASTING) }
        // Back on this device where the receiver was: paused after Google Cast, as Android leaves it; a
        // LAN receiver hands back play or pause as it was.
        if (handBackPaused || left?.kind == RemoteKind.GOOGLE_CAST) {
            playWhenReady = false
        } else if (left != null && left.kind.isLan && !resumeLocalOnError) {
            // A receiver that failed hands back paused; otherwise as it last reported (paused at the
            // receiver stays paused), or the app's own wish if it never reported.
            val status = left.status.value
            when {
                status.error != null -> playWhenReady = false
                !remoteLoadingAtLeave -> playWhenReady = status.playing
            }
        }
        if (currentMediaItem != null) {
            load(position)
            if (resumeLocalOnError && !playWhenReady) playWhenReady = true
        }
    }

    /**
     * Hands the current track to the receiver: the same stream URL the local player would fetch (the
     * receiver plays googlevideo URLs itself, as Android's CastHandoffManager sends them), AAC for a
     * song and HLS for a video.
     */
    private fun remoteLoad(position: Long) {
        val media = currentMediaItem ?: return
        val request = ++generation
        loadJob?.cancel()
        remoteEndHandled = false
        remotePositionMs = position
        remoteStatusAt = TimeSource.Monotonic.markNow()
        remoteLoading = true
        setState(PlayerConstants.STATE_BUFFERING)
        val renderer = remote ?: return
        loadJob =
            scope.launch {
                try {
                    if (renderer.kind.isLan) {
                        // A LAN receiver resolves its own AAC stream behind the session's proxy.
                        renderer.load(media.toRemoteMedia(), position, playWhenReady)
                        return@launch
                    }
                    val wantsVideo = watchVideoEnabled && media.isVideo()
                    val audio =
                        if (wantsVideo) {
                            null
                        } else {
                            withContext(Dispatchers.IO) {
                                streams.getStream(dataStore, media.mediaId, false, false, audioMimeType = "audio/mp4").filterNotNull().firstOrNull()
                            }
                        }
                    val url =
                        audio ?: withContext(Dispatchers.IO) {
                            streams.getStream(dataStore, media.mediaId, false, wantsVideo, muxed = true).filterNotNull().firstOrNull()
                        } ?: error("No stream to cast")
                    if (request != generation) return@launch
                    val contentType = if (url.contains(".m3u8")) "application/x-mpegURL" else "audio/mp4"
                    renderer.load(media.toRemoteMedia(url, contentType), position, playWhenReady)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (error: Exception) {
                    if (request == generation) fail(error.message ?: "Cast failed")
                } finally {
                    if (request == generation) {
                        remoteLoading = false
                        // A LAN renderer's status now describes the new track. Google Cast's still
                        // describes the old one until the receiver reports: replaying it would read the
                        // old track's end as the new one's.
                        if (remote === renderer && renderer.kind.isLan) onRemoteStatus(renderer, renderer.status.value)
                    }
                }
            }
    }

    // ---------- Skip silence ----------

    private fun skipSilenceIfNeeded() {
        if (!skipSilenceEnabled || fadingDeck != null) return
        val id = currentMediaItem?.mediaId ?: return
        val silences = cache.analysisOf(id)?.silences ?: return requestAnalysis(id)
        val position = currentPosition
        if (position - lastSilenceSeekAt in 0..SILENCE_SEEK_GUARD_MS) return
        var i = 0
        while (i + 1 < silences.size) {
            val start = silences[i]
            val end = silences[i + 1]
            if (position in start until end - SILENCE_MIN_JUMP_MS) {
                lastSilenceSeekAt = end
                seekTo(end)
                return
            }
            i += 2
        }
    }

    // ---------- Crossfade ----------

    private fun nextIndexOrNull(): Int? {
        val position = order.indexOf(index)
        if (position < 0) return null
        return order.getOrNull(position + 1) ?: if (repeatMode == PlayerConstants.REPEAT_MODE_ALL) order.firstOrNull() else null
    }

    private fun checkCrossfade() {
        if (crossfadeJob?.isActive == true || fadingDeck != null || crossfadeGaveUpGeneration == generation) return
        if (!crossfadeEnabled || crossfadeSuppressed || crossfadeHeldBySleepTimer || repeatMode == PlayerConstants.REPEAT_MODE_ONE) return
        // Both tracks must be on the engine: video and HLS play through AVPlayer.
        if (backend != Backend.ENGINE) return
        if (state != PlayerConstants.STATE_READY) return
        val nextIndex = nextIndexOrNull() ?: return
        val current = currentMediaItem ?: return
        val next = items.getOrNull(nextIndex) ?: return
        if (watchVideoEnabled && (current.isVideo() || next.isVideo())) return
        if (LiveStreamRegistry.isLive(current.mediaId) || LiveStreamRegistry.isLive(next.mediaId)) return
        if (skipCrossfadeInAlbum && current.mediaId in albumTrackIds && next.mediaId in albumTrackIds) return
        val total = duration
        if (total <= 0) return
        val auto = crossfadeDurationMs == DataStoreManager.CROSSFADE_DURATION_AUTO
        if (auto) {
            listOf(current.mediaId, next.mediaId).forEach { id ->
                if (metaRequested.add(id)) scope.launch { autoMix.loadAudioMetaIfNeeded(id) }
            }
            autoMix.measureTrackStructures(current.mediaId, next.mediaId)
        }
        val fadeMs = if (auto) autoMix.resolveAutoCrossfadeDurationMs(current.mediaId, next.mediaId) else crossfadeDurationMs
        if (total < maxOf(IosAutoMix.MIN_CROSSFADE_TRACK_MS, fadeMs * 3L)) return
        val position = currentPosition
        val speedRatio = if (auto) autoMix.calculateBpmSpeedRatio(current.mediaId, next.mediaId) else 1f
        val pitchRatio = if (auto) autoMix.calculateKeyPitchRatio(current.mediaId, next.mediaId) else 1f
        val plan = if (auto) autoMix.transitionPlan(current.mediaId, next.mediaId) else null
        if (plan != null && position < plan.outgoingStartMs - PLAN_TOLERANCE_MS) return
        val placed = plan?.startingAt(position)
        when {
            placed != null -> startCrossfade(nextIndex, plan, placed.durationMs, speedRatio, pitchRatio)
            total - position <= fadeMs + PREPARE_LEAD_MS ->
                startCrossfade(nextIndex, null, (total - position - PREPARE_LEAD_MS).coerceIn(1_000L, fadeMs.toLong()), speedRatio, pitchRatio)
        }
    }

    /**
     * Gets the next track ready on the other deck and fades into it. Both decks play into one engine, so
     * the hand-over has no gap, and AutoMix moves the outgoing track's speed and key on its time-pitch unit
     * step by step without a dropout. Where the blend sits is worked out once the track is ready, not when
     * the fade was asked for: getting the next track ready takes time while the outgoing one plays on.
     */
    private fun startCrossfade(
        nextIndex: Int,
        plan: TransitionPlan?,
        durationMs: Long,
        speedRatio: Float,
        pitchRatio: Float,
    ) {
        val media = items.getOrNull(nextIndex) ?: return
        val requestGeneration = generation
        val outgoing = currentDeck
        val incoming = otherDeck

        // The sleep timer can be set while the next track is getting ready.
        fun stillWanted() = requestGeneration == generation && playWhenReady && !released && !crossfadeHeldBySleepTimer

        // On the beat it counts what the outgoing track hands to the output, which can hold it for a while: what the
        // incoming one hands over at that moment is heard together with it.
        fun outgoingMs() = if (plan?.beatMatch != null) outgoing.positionMs(0.0) else currentPosition

        fun dropIncoming(giveUp: Boolean) {
            incoming.stop()
            if (giveUp) crossfadeGaveUpGeneration = requestGeneration
        }
        crossfadeJob =
            scope.launch {
                val source =
                    try {
                        openSource(media, wantsVideo = false)
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (error: Exception) {
                        Logger.w(TAG, "Crossfade: next track unavailable, plain transition instead: ${error.message}")
                        crossfadeGaveUpGeneration = requestGeneration
                        return@launch
                    }
                if (source !is PlaybackSource.Engine) {
                    // Only offered as HLS: AVPlayer plays it, after a plain transition.
                    crossfadeGaveUpGeneration = requestGeneration
                    return@launch
                }
                if (requestGeneration != generation) {
                    source.bytes.close()
                    return@launch
                }
                val processor = newEngineProcessor()
                val firstGuess = plan?.startingAt(outgoingMs())?.incomingStartMs ?: 0L
                val loaded =
                    try {
                        withTimeout(READY_TIMEOUT_MS) { incoming.load(source.bytes, media.mediaId, firstGuess, processor) }
                        true
                    } catch (timeout: TimeoutCancellationException) {
                        false
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (error: Exception) {
                        false
                    }
                if (!loaded) {
                    Logger.w(TAG, "Crossfade: next track never got ready, plain transition instead")
                    dropIncoming(giveUp = true)
                    return@launch
                }
                applyNormalization(processor, media.mediaId)
                incoming.setTempo(playbackParameters.speed, playbackParameters.pitch)
                if (!stillWanted()) {
                    dropIncoming(giveUp = false)
                    return@launch
                }
                // On the beat it begins with a bar of the outgoing track, and this can be up to a second early.
                while (plan?.beatMatch != null && stillWanted() && outgoingMs() < plan.outgoingStartMs) {
                    delay(((plan.outgoingStartMs - outgoingMs()) / playbackParameters.speed).toLong().coerceAtLeast(5))
                }
                val placed = plan?.startingAt(outgoingMs())
                val placedAt = TimeSource.Monotonic.markNow()
                if (plan != null && placed == null) {
                    // The window went by while the track got ready; a plain fade near the end takes over.
                    dropIncoming(giveUp = false)
                    return@launch
                }
                // A fade that starts later than planned starts the incoming track as much later.
                if (placed != null && abs(placed.incomingStartMs - firstGuess) > INCOMING_SLIP_MS) {
                    val restarted = incoming.seek(placed.incomingStartMs)
                    if (restarted == null || !incoming.awaitBuffered(restarted, CUE_TIMEOUT_MS)) {
                        dropIncoming(giveUp = false)
                        return@launch
                    }
                }
                if (!stillWanted()) {
                    dropIncoming(giveUp = false)
                    return@launch
                }

                // Ends where it was meant to: less the time it took to get here, and never past what is
                // left of the outgoing track (a tempo ramp, when there is one, uses it up faster).
                val plannedMs =
                    if (placed != null) {
                        placed.durationMs - placedAt.elapsedNow().inWholeMilliseconds
                    } else {
                        minOf(durationMs, ((duration - currentPosition) / maxOf(1f, speedRatio)).toLong())
                    }
                val fadeMs = plannedMs.coerceAtLeast(MIN_FADE_MS)
                ensureActive()
                val target = indexOfRow(media.rowId)
                if (target < 0) {
                    dropIncoming(giveUp = false)
                    return@launch
                }
                val beatMatch = placed?.beatMatch
                // On the outgoing track's tempo from its first beat.
                if (beatMatch != null) incoming.setTempo(beatMatch.incomingSpeed(1f) * playbackParameters.speed, playbackParameters.pitch)
                val outgoingProcessor = outgoing.processor
                if (djCrossfadeEnabled) {
                    outgoingProcessor?.djFilterType = BiquadFilter.FilterType.LOW_PASS
                    outgoingProcessor?.djCutoffHz = IosAutoMix.LPF_START_HZ
                    outgoingProcessor?.djFilterEnabled = true
                    processor.djFilterType = BiquadFilter.FilterType.HIGH_PASS
                    processor.djCutoffHz = IosAutoMix.HPF_START_HZ
                    processor.djFilterEnabled = true
                }
                // The volumes ramp in the processors, on the clock of the audio being rendered.
                outgoingProcessor?.startFade(fadeMs, fadeIn = false)
                processor.startFade(fadeMs, fadeIn = true)
                processor.markStarted()
                incoming.playing = true
                val fadeStart = TimeSource.Monotonic.markNow()

                // Hand over: from here the incoming deck is "current", as Desktop does at the start of a fade.
                crossfadeFrom = currentMediaItem
                deckIndex = engineDecks.indexOf(incoming)
                fadingDeck = outgoing
                index = target
                setState(PlayerConstants.STATE_READY)
                listeners.toList().forEach { it.onCrossfadeStateChanged(true) }
                listeners.toList().forEach { it.onMediaItemTransition(currentMediaItem, PlayerConstants.MEDIA_ITEM_TRANSITION_REASON_AUTO) }

                // AutoMix: the outgoing track reaches the incoming one's tempo and key over the first part of the fade.
                // Mixed on the beat, both glide from the one tempo to the other through all of it.
                val speed = playbackParameters.speed
                val pitch = playbackParameters.pitch
                val rampTempo = speedRatio != 1f || pitchRatio != 1f
                val beatLock = beatMatch?.let(::BeatLock)
                var askAt = BeatLock.ASKED_AFTER_MS
                var correction = 1f
                while (true) {
                    val elapsed = fadeStart.elapsedNow().inWholeMilliseconds
                    val progress = (elapsed.toFloat() / fadeMs).coerceIn(0f, 1f)
                    val linear = (progress / IosAutoMix.BPM_RAMP_PORTION).coerceAtMost(1f)
                    val ramp = linear * linear * (3f - 2f * linear)
                    if (beatMatch != null && beatLock != null) {
                        if (elapsed >= askAt) {
                            askAt = elapsed + BEAT_STEP_MS
                            val latency = host.outputLatencySeconds
                            correction = beatLock.correction(outgoing.positionMs(latency).toDouble(), incoming.positionMs(latency).toDouble())
                        }
                        val outgoingSpeed = beatMatch.outgoingSpeed(progress)
                        // What the user chooses meanwhile counts for both.
                        val chosen = playbackParameters
                        outgoing.setTempo(outgoingSpeed * chosen.speed, autoMix.lerp(1f, pitchRatio, ramp) * chosen.pitch)
                        incoming.setTempo(beatMatch.incomingSpeed(outgoingSpeed) * correction * chosen.speed, chosen.pitch)
                    } else if (rampTempo) {
                        outgoing.setTempo(autoMix.lerp(1f, speedRatio, ramp) * speed, autoMix.lerp(1f, pitchRatio, ramp) * pitch)
                    }
                    if (progress >= 1f) break
                    delay(TEMPO_STEP_MS)
                }
                beatLock?.let {
                    Logger.i(TAG, "AutoMix on the beat: x${beatMatch?.ratio}, ${it.firstBehindMs?.roundToInt()} ms late at first, ${it.behindMs.roundToInt()} at the end")
                }
                finishCrossfadeNow()
            }
    }

    /** Ends a running fade on the incoming track at full volume. */
    private fun finishCrossfadeNow() {
        val fading = fadingDeck ?: return
        crossfadeJob?.cancel()
        crossfadeJob = null
        fadingDeck = null
        fading.stop()
        currentDeck.processor?.let {
            it.endFade()
            it.djFilterEnabled = false
        }
        applyTempo()
        val left = crossfadeFrom
        crossfadeFrom = null
        settleQueue(left)
        listeners.toList().forEach { it.onCrossfadeStateChanged(false) }
        prefetchNext()
    }

    /**
     * Called before anything moves the queue or stops playback: a fade in progress ends, and a next
     * track still being prepared is dropped.
     */
    private fun abortCrossfade() {
        if (fadingDeck != null) {
            finishCrossfadeNow()
        } else if (crossfadeJob?.isActive == true) {
            crossfadeJob?.cancel()
            crossfadeJob = null
            otherDeck.stop()
        }
    }

    private fun indexOfRow(rowId: Long): Int = items.indexOfFirst { it.rowId == rowId }

    private fun rebuildOrder() {
        order.clear()
        if (shuffleModeEnabled) {
            val leading = listOfNotNull(crossfadeFrom, currentMediaItem)
                .map { indexOfRow(it.rowId) }.filter { it >= 0 }.distinct()
            order.addAll(QueueRules.shuffledOrder(items, leading))
        } else {
            order.addAll(items.indices)
        }
    }

    private fun insertIntoOrder(at: Int, item: GenericMediaItem) {
        if (!shuffleModeEnabled || order.size != items.size - 1 || order.any { it !in 0 until items.lastIndex }) {
            rebuildOrder()
            return
        }
        for (i in order.indices) if (order[i] >= at) order[i]++
        val rows = order.map { items[it] }
        order.add(QueueRules.appendSlot(rows, order.indexOf(index), item), at)
    }

    /** Takes the removed playlist indices [from, to) out of the order, renumbering the rest in place. */
    private fun removeFromOrder(from: Int, to: Int) {
        if (!shuffleModeEnabled) { order.clear(); order.addAll(items.indices); return }
        val count = to - from
        order.removeAll { it in from until to }
        for (i in order.indices) if (order[i] >= to) order[i] -= count
        if (order.size != items.size) rebuildOrder()
    }
    private fun timeline() { listeners.toList().forEach { it.onTimelineChanged(getCurrentMediaTimeLine(), "playlist_changed") } }

    private fun applyEdit(playRowId: Long? = null, edit: (QueueState) -> QueueEdit?): Boolean {
        val current = currentMediaItem ?: return false
        val rows = getCurrentMediaTimeLine()
        val at = order.indexOf(index)
        if (at < 0) return false
        val original = if (shuffleModeEnabled) items.toList() else rows
        val state = QueueState(rows, at, setOfNotNull(current.rowId, crossfadeFrom?.rowId), original, shuffleModeEnabled)
        val edited = edit(state) ?: return false
        val placed = QueueRules.place(original, edited, playRowId ?: current.rowId, state.isShuffled) ?: return false

        items.clear()
        items.addAll(placed.playlist)
        order.clear()
        order.addAll(placed.order)
        index = placed.current
        return true
    }

    override fun editQueue(edit: (QueueState) -> QueueEdit?, onDone: (Boolean) -> Unit) {
        var answered = false
        fun apply() {
            if (!released && fadingDeck == null) abortCrossfade()
            val edited = !released && applyEdit(edit = edit)
            answered = true
            onDone(edited)
            if (edited) {
                timeline()
                prefetchNext()
            }
        }
        if (NSThread.isMainThread) {
            try {
                apply()
            } finally {
                if (!answered) onDone(false)
            }
        } else {
            scope.launch { apply() }.invokeOnCompletion { if (!answered) onDone(false) }
        }
    }

    private fun settleQueue(left: GenericMediaItem? = null): Boolean {
        if (fadingDeck != null) return false
        val edited = applyEdit { QueueRules.settle(it.rows, it.current, setOfNotNull(left?.rowId)) }
        if (edited) timeline()
        return edited
    }

    private fun select(newIndex: Int, reason: Int) {
        val rowId = items.getOrNull(newIndex)?.rowId ?: return
        jumpTo(rowId, 0, tapped = false, reason = reason)
    }

    private fun jumpTo(rowId: Long, position: Long, tapped: Boolean, reason: Int = PlayerConstants.MEDIA_ITEM_TRANSITION_REASON_SEEK) {
        if (indexOfRow(rowId) < 0) return
        abortCrossfade()
        goTo(rowId, position, tapped, reason)
    }

    private fun goTo(rowId: Long, position: Long, tapped: Boolean, reason: Int) {
        val target = indexOfRow(rowId)
        if (target < 0) return
        val left = currentMediaItem
        val rewritten = tapped && left?.rowId != rowId
        if (rewritten) {
            if (!applyEdit(playRowId = rowId) { QueueRules.play(it.rows, it.current, rowId) }) return
        } else {
            index = target
        }
        if (tapped) internalPlayWhenReady = true
        loadJob?.cancel()
        if (!settleQueue(left) && rewritten) timeline()
        listeners.toList().forEach { it.onMediaItemTransition(currentMediaItem, reason) }
        load(position)
    }

    private fun next(reason: Int) {
        abortCrossfade()
        nextIndexOrNull()?.let { select(it, reason) }
    }

    override fun play() = mutate {
        // On a receiver: Play goes there (applyPlayback); nothing local is prepared. A queue that
        // ended on the receiver starts its last track over.
        if (remoteActive) {
            if (state == PlayerConstants.STATE_ENDED) {
                playWhenReady = true
                remoteLoad(0)
            } else {
                playWhenReady = true
            }
            return@mutate
        }
        if (state == PlayerConstants.STATE_ENDED && backend != Backend.NONE) {
            // A track parked at its end plays nothing; start it over, as Android and Desktop do.
            pendingSeekPosition = 0
            if (backend == Backend.ENGINE) currentDeck.seek(0) else videoPlayer.seekToTime(CMTimeMakeWithSeconds(0.0, 1000))
            setState(PlayerConstants.STATE_READY)
        }
        playWhenReady = true
        if (backend == Backend.NONE && loadJob?.isActive != true) prepare()
    }
    override fun pause() {
        // Paused by the user while something else has the sound, as "Pause" said to Siri is: it stays paused after that.
        resumeAfterInterruption = false
        playWhenReady = false
        // The sleep timer expects its attenuation to clear only after playback has paused.
        mutate { sleepFadeFactor = 1f }
    }
    override fun stop() = mutate {
        abortCrossfade()
        playWhenReady = false; loadJob?.cancel(); generation++; pendingSeekPosition = 0
        currentDeck.stop(); stopVideo(); backend = Backend.NONE
        setLoading(false); setState(PlayerConstants.STATE_IDLE)
    }
    override fun prepare() = mutate {
        if (index < 0 && items.isNotEmpty()) index = 0
        if (backend == Backend.NONE && loadJob?.isActive != true) load()
    }
    override fun seekTo(positionMs: Long) = mutate {
        if (remoteActive) {
            val renderer = remote
            scope.launch { runCatching { renderer?.seek(positionMs.coerceAtLeast(0)) } }
            listeners.toList().forEach { it.onSeeked(positionMs.coerceAtLeast(0)) }
            return@mutate
        }
        // A fade lands on its incoming track; a next track still cued would hand over after the seek.
        abortCrossfade()
        val position = positionMs.coerceAtLeast(0)
        pendingSeekPosition = position
        when (backend) {
            Backend.ENGINE -> currentDeck.seek(position)
            Backend.VIDEO -> videoPlayer.seekToTime(CMTimeMakeWithSeconds(position / 1000.0, 1000))
            Backend.NONE -> Unit
        }
        listeners.toList().forEach { it.onSeeked(position) }
    }
    override fun seekTo(mediaItemIndex: Int, positionMs: Long) {
        val rowId = items.getOrNull(mediaItemIndex)?.rowId ?: return
        mutate { jumpTo(rowId, positionMs, tapped = false) }
    }
    override fun playRow(rowId: Long) = mutate { jumpTo(rowId, 0, tapped = true) }
    override fun seekBack() = seekTo((currentPosition - 10_000).coerceAtLeast(0))
    override fun seekForward() = seekTo(if (duration > 0) (currentPosition + 10_000).coerceAtMost(duration) else currentPosition + 10_000)
    override fun seekToNext() = mutate { next(PlayerConstants.MEDIA_ITEM_TRANSITION_REASON_SEEK) }
    override fun seekToPrevious() { if (currentPosition > 3_000) seekTo(0) else seekToPreviousMediaItem() }
    override fun seekToPreviousMediaItem() = mutate {
        abortCrossfade()
        val target = order.getOrNull(order.indexOf(index) - 1)
            ?: if (repeatMode == PlayerConstants.REPEAT_MODE_ALL) order.lastOrNull() else null
        if (target != null) select(target, PlayerConstants.MEDIA_ITEM_TRANSITION_REASON_SEEK) else seekTo(0)
    }
    override fun setMediaItem(mediaItem: GenericMediaItem) = mutate { clearMediaItems(); addMediaItem(mediaItem) }
    override fun addMediaItem(mediaItem: GenericMediaItem) = mutate { addMediaItem(items.size, mediaItem) }
    private fun addMediaItem(at: Int, mediaItem: GenericMediaItem) {
        val wasEmpty = items.isEmpty()
        // A caller can append the same item twice; those are two distinct queue rows.
        val row = if (indexOfRow(mediaItem.rowId) < 0) {
            mediaItem
        } else {
            val rowId = kotlin.random.Random.nextLong(1, Long.MAX_VALUE)
            mediaItem.track?.let { mediaItem.asRow(it, mediaItem.queueSource, rowId) } ?: mediaItem.copy(rowId = rowId)
        }
        items.add(at, row)
        if (index >= at) index++
        if (index < 0) index = 0
        if (wasEmpty) rebuildOrder() else insertIntoOrder(at, row)
        timeline()
        if (wasEmpty) listeners.toList().forEach {
            it.onMediaItemTransition(currentMediaItem, PlayerConstants.MEDIA_ITEM_TRANSITION_REASON_PLAYLIST_CHANGED)
        }
    }
    override fun removeMediaItem(index: Int) = mutate {
        if (index !in items.indices) return@mutate
        if (fadingDeck == null) abortCrossfade()
        removeRange(index, index + 1)
    }
    override fun removeMediaItems(fromIndex: Int, toIndex: Int, onRemoved: (List<String>) -> Unit) = mutate {
        if (fromIndex !in 0..items.size || toIndex !in fromIndex..items.size) { onRemoved(emptyList()); return@mutate }
        // A fade remembers nothing by position here, but its incoming track must not vanish under it.
        if (fadingDeck != null || crossfadeJob?.isActive == true) { onRemoved(emptyList()); return@mutate }
        removeRange(fromIndex, toIndex, onRemoved)
    }
    private fun removeRange(fromIndex: Int, toIndex: Int, onRemoved: (List<String>) -> Unit = {}) {
        val oldIndex = index
        val removedCurrent = oldIndex in fromIndex until toIndex
        val removed = items.subList(fromIndex, toIndex).map { it.mediaId }
        items.subList(fromIndex, toIndex).clear()
        index = when {
            items.isEmpty() -> -1
            oldIndex >= toIndex -> oldIndex - (toIndex - fromIndex)
            removedCurrent -> fromIndex.coerceAtMost(items.lastIndex)
            else -> oldIndex
        }
        removeFromOrder(fromIndex, toIndex); onRemoved(removed); timeline()
        if (removedCurrent) { if (items.isEmpty()) {
            stop()
            listeners.toList().forEach { it.onMediaItemTransition(null, PlayerConstants.MEDIA_ITEM_TRANSITION_REASON_PLAYLIST_CHANGED) }
        } else select(index, PlayerConstants.MEDIA_ITEM_TRANSITION_REASON_PLAYLIST_CHANGED) }
    }
    override fun moveMediaItem(fromIndex: Int, toIndex: Int) = mutate {
        if (fromIndex !in items.indices || toIndex !in items.indices) return@mutate
        items.add(toIndex, items.removeAt(fromIndex))
        index = when {
            index == fromIndex -> toIndex
            fromIndex < index && toIndex >= index -> index - 1
            fromIndex > index && toIndex <= index -> index + 1
            else -> index
        }
        rebuildOrder(); timeline()
    }
    override fun clearMediaItems() = mutate {
        items.clear(); order.clear(); index = -1
        stop()
        timeline()
        listeners.toList().forEach { it.onMediaItemTransition(null, PlayerConstants.MEDIA_ITEM_TRANSITION_REASON_PLAYLIST_CHANGED) }
    }
    override fun replaceMediaItem(index: Int, mediaItem: GenericMediaItem) = mutate {
        if (index in items.indices) { items[index] = mediaItem; timeline() }
    }
    override fun getMediaItemAt(index: Int): GenericMediaItem? = items.getOrNull(index)
    override fun getCurrentMediaTimeLine(): List<GenericMediaItem> = order.mapNotNull(items::getOrNull)
    override fun getUnshuffledIndex(shuffledIndex: Int): Int = order.getOrElse(shuffledIndex) { -1 }
    override val isPlaying get() =
        when {
            remoteActive -> remote?.status?.value?.playing == true
            backend == Backend.ENGINE ->
                state == PlayerConstants.STATE_READY && host.running && currentDeck.playing && !currentDeck.starved
            backend == Backend.VIDEO ->
                videoPlayer.timeControlStatus == AVPlayerTimeControlStatusPlaying && videoPlayer.error == null
            else -> false
        }
    override val currentPosition get() =
        when {
            remoteActive -> {
                // The receiver reports its position now and then; carry it forward while it plays.
                val status = remote?.status?.value ?: RemoteStatus()
                remotePositionMs + if (status.playing && status.error == null) remoteStatusAt.elapsedNow().inWholeMilliseconds else 0L
            }
            backend == Backend.ENGINE -> currentDeck.positionMs(host.outputLatencySeconds)
            backend == Backend.VIDEO && videoPlayer.currentItem?.status == AVPlayerItemStatusReadyToPlay ->
                secondsToMillis(CMTimeGetSeconds(videoPlayer.currentTime()))
            // Still loading: where it will start, as ExoPlayer reports during preparation, not 0.
            else -> pendingSeekPosition
        }
    override val duration get() =
        when {
            remoteActive -> remote?.status?.value?.durationMs ?: 0L
            backend == Backend.ENGINE -> currentDeck.durationMs
            backend == Backend.VIDEO -> videoPlayer.currentItem?.let { secondsToMillis(CMTimeGetSeconds(it.duration)) } ?: 0L
            else -> 0L
        }
    override val bufferedPosition get() =
        when (backend) {
            Backend.ENGINE -> currentDeck.bufferedMs
            Backend.VIDEO -> videoPlayer.currentItem?.loadedTimeRanges?.lastOrNull()?.let {
                val range = (it as NSValue).CMTimeRangeValue
                secondsToMillis(CMTimeGetSeconds(CMTimeRangeGetEnd(range)))
            } ?: 0L
            Backend.NONE -> 0L
        }
    override val bufferedPercentage get() = if (duration > 0) (bufferedPosition * 100 / duration).toInt().coerceIn(0, 100) else 0
    override val currentMediaItem get() = items.getOrNull(index)
    override val currentMediaItemIndex get() = index
    override val mediaItemCount get() = items.size
    override val contentPosition get() = currentPosition
    override val playbackState get() = state
    override fun hasNextMediaItem() = index in items.indices && (order.indexOf(index) < order.lastIndex || repeatMode == PlayerConstants.REPEAT_MODE_ALL)
    override fun hasPreviousMediaItem() = order.indexOf(index) > 0 || (items.isNotEmpty() && repeatMode == PlayerConstants.REPEAT_MODE_ALL)
    override var shuffleModeEnabled = false
        set(value) {
            mutate {
                if (field == value) return@mutate
                if (fadingDeck == null) abortCrossfade()
                field = value
                rebuildOrder()
                settleQueue()
                listeners.toList().forEach { it.onShuffleModeEnabledChanged(value, getCurrentMediaTimeLine()) }
            }
        }
    override var repeatMode = PlayerConstants.REPEAT_MODE_OFF
        set(value) { mutate { field = value; listeners.toList().forEach { it.onRepeatModeChanged(value) } } }
    private var internalPlayWhenReady = false
    override var playWhenReady: Boolean
        get() = internalPlayWhenReady
        set(value) { mutate { internalPlayWhenReady = value; applyPlayback() } }

    /** Songs: the decks' time-pitch units. Video: AVPlayer's rate (pitch kept by the spectral algorithm), pitch in the tap. */
    override var playbackParameters = GenericPlaybackParameters.DEFAULT
        set(value) {
            mutate {
                field = value
                audioSettings.pitch = value.pitch
                applyTempo()
                if (backend == Backend.VIDEO && playWhenReady) videoPlayer.rate = value.speed
            }
        }
    override val audioSessionId = PlayerConstants.AUDIO_SESSION_ID_UNSET
    override var volume = 1f
        set(value) { mutate { field = value.coerceIn(0f, 1f); applyVolumes(); listeners.toList().forEach { it.onVolumeChanged(field) } } }
    override var sleepFadeFactor = 1f
        set(value) { mutate { field = value.coerceIn(0f, 1f); applyVolumes() } }

    override fun setEqualizer(bandsDb: List<Float>, preampDb: Float) {
        audioSettings.eq = EqCurve(bandsDb, preampDb)
    }

    override fun setAudioEffects(effects: AudioEffects) {
        audioSettings.effects = effects
    }

    override fun setEightD(effect: EightDEffect?) {
        audioSettings.orbit.setEffect(effect)
    }

    override val eightDAvailable: StateFlow<Boolean> get() = eightDAvailableFlow

    override fun bassPulse(mediaId: String, positionMs: Long): Float {
        val analysis = cache.analysisOf(mediaId)
        if (analysis == null) requestAnalysis(mediaId)
        return analysis?.bass?.pulseAt(positionMs) ?: 0f
    }

    /** What the engine has decoded, or for a track AVPlayer plays its whole file once that is analysed. */
    override fun musicLevels(mediaId: String, positionMs: Long): FloatArray? {
        heardLevels.at(mediaId, positionMs)?.let { return it }
        val analysis = cache.analysisOf(mediaId)
        if (analysis == null) requestAnalysis(mediaId)
        return analysis?.levels?.at(positionMs)
    }

    override suspend fun loadWaveform(mediaId: String, onProgress: (FloatArray) -> Unit): FloatArray? {
        // The waveform comes from the cached file, which fills within seconds of the track starting.
        repeat(WAVEFORM_ATTEMPTS) {
            cache.analysis(mediaId, downloadedAudio(mediaId))?.let { return it.waveform }
            delay(WAVEFORM_RETRY_MS)
        }
        return null
    }

    /**
     * The output the sound is leaving by, as the caption under the player names it. iOS lets an app read
     * its current route but not list or pick among the others (that is the system route picker), so
     * this holds the active output(s) only. The built-in speaker carries the device's name, as
     * Android's AudioOutputRouter does; every other port carries the name iOS gives it.
     */
    override val audioOutputs: StateFlow<List<AudioOutput>> get() = outputs

    /** The route is the system's own answer here, so its first port is never a guess. */
    override val activeOutput: StateFlow<AudioOutput?> get() = activeOutputFlow

    override fun refreshAudioOutputs() = mutate { publishOutputs() }

    private fun publishOutputs() {
        val ports = AVAudioSession.sharedInstance().currentRoute.outputs.filterIsInstance<AVAudioSessionPortDescription>()
        host.refreshLatency()
        outputs.value =
            ports
                .map { port ->
                    val kind =
                        when (port.portType) {
                            AVAudioSessionPortBuiltInSpeaker, AVAudioSessionPortBuiltInReceiver -> AudioOutputKind.DEVICE_SPEAKER
                            AVAudioSessionPortHeadphones -> AudioOutputKind.WIRED
                            AVAudioSessionPortBluetoothA2DP, AVAudioSessionPortBluetoothLE, AVAudioSessionPortBluetoothHFP -> AudioOutputKind.BLUETOOTH
                            AVAudioSessionPortUSBAudio -> AudioOutputKind.USB
                            AVAudioSessionPortHDMI -> AudioOutputKind.HDMI
                            else -> AudioOutputKind.OTHER
                        }
                    AudioOutput(
                        id = port.UID,
                        name = if (kind == AudioOutputKind.DEVICE_SPEAKER) UIDevice.currentDevice.name else port.portName,
                        kind = kind,
                        isActive = true,
                        key =
                            when (kind) {
                                AudioOutputKind.DEVICE_SPEAKER -> "speaker"
                                AudioOutputKind.WIRED -> "wired"
                                else -> "${kind.name.lowercase()}:${port.portName}"
                            },
                    )
                }
        activeOutputFlow.value = outputs.value.firstOrNull()
    }

    override var crossfadeSuppressed = false
    override var crossfadeHeldBySleepTimer = false
    override var albumTrackIds: Set<String> = emptySet()
    override var skipSilenceEnabled = false
    override fun addListener(listener: MediaPlayerListener) { listeners.add(listener) }
    override fun removeListener(listener: MediaPlayerListener) { listeners.remove(listener) }
    override fun release() = mutate {
        released = true; generation++; loadJob?.cancel(); crossfadeJob?.cancel()
        engineDecks.forEach { it.release() }
        host.rebuild()
        stopVideo()
        observers.forEach(notifications::removeObserver); observers.clear(); listeners.clear(); scope.cancel()
    }
    private fun secondsToMillis(seconds: Double): Long = if (seconds.isFinite() && seconds >= 0) (seconds * 1000).toLong() else 0L

    private companion object {
        const val TAG = "AvPlayerAdapter"
        const val TICK_MS = 100L
        const val MAX_RETRY_COUNT = 2
        const val PREPARE_LEAD_MS = 1_500L
        const val PLAN_TOLERANCE_MS = 1_000L
        const val READY_TIMEOUT_MS = 8_000L

        // How long the next track may take to decode again from a later start before the fade is dropped.
        const val CUE_TIMEOUT_MS = 3_000L

        // How often AutoMix moves the outgoing track's speed and key; the time-pitch unit takes any step.
        const val TEMPO_STEP_MS = 50L
        const val BEAT_STEP_MS = 400L

        // A fade starting this much later than planned restarts the incoming track from the moved place.
        const val INCOMING_SLIP_MS = 150L

        // Output latency beyond which a pause rewinds to what was heard (AirPlay, Bluetooth).
        const val PAUSE_REWIND_LATENCY_S = 0.3

        // A route change settles before the engine restarts on the new output.
        const val CONFIGURATION_SETTLE_MS = 150L

        // Shortest fade worth running when little of the outgoing track is left.
        const val MIN_FADE_MS = 500L
        const val SILENCE_MIN_JUMP_MS = 300L
        const val SILENCE_SEEK_GUARD_MS = 500L
        const val ANALYSIS_RETRY_MS = 30_000L
        const val WAVEFORM_ATTEMPTS = 40
        const val WAVEFORM_RETRY_MS = 500L
    }
}

/**
 * The ceiling for a "1080p" / "720p" / "360p" label: a square whose side is that height's 16:9 width,
 * so a landscape video stops at that height and a portrait one at the same long side.
 */
private fun videoSquare(label: String): kotlinx.cinterop.CValue<platform.CoreGraphics.CGSize>? {
    val height = label.removeSuffix("p").toIntOrNull() ?: return null
    val side = height * 16.0 / 9.0
    return platform.CoreGraphics.CGSizeMake(side, side)
}
