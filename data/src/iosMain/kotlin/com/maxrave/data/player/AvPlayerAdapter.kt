@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package com.maxrave.data.player

import com.maxrave.data.io.fileSystem
import com.maxrave.data.player.dsp.BiquadFilter
import com.maxrave.domain.data.player.*
import com.maxrave.domain.extension.isVideo
import com.maxrave.domain.manager.DataStoreManager
import com.maxrave.domain.mediaservice.automix.TransitionPlan
import com.maxrave.domain.mediaservice.player.MediaPlayerInterface
import com.maxrave.domain.mediaservice.player.MediaPlayerListener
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
import kotlin.coroutines.resume
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sin
import kotlin.time.TimeSource

/**
 * The iOS player: two AVPlayers ("decks") so a crossfade can run both at once, each item carrying an
 * audio tap ([TrackAudioProcessor]) for the equalizer, delay, reverb, 8D, pitch and normalisation, and
 * audio served through [IosAudioCache] so a track plays again without the network.
 *
 * All queue and AVFoundation mutations are serialized on the main dispatcher.
 */
class AvPlayerAdapter internal constructor(
    private val dataStore: DataStoreManager,
    private val streams: StreamRepository,
    private val cache: IosAudioCache,
) : MediaPlayerInterface {
    private val decks = listOf(Deck(AVPlayer()), Deck(AVPlayer()))
    private var deckIndex = 0
    private val currentDeck get() = decks[deckIndex]
    private val otherDeck get() = decks[1 - deckIndex]
    private val currentPlayerFlow = MutableStateFlow(decks[0].player)

    /** The player the listener hears as "current"; changes when a crossfade hands over. */
    val currentPlayer: StateFlow<AVPlayer> = currentPlayerFlow.asStateFlow()
    val nativePlayer: AVPlayer get() = currentDeck.player

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val audioSettings = IosAudioSettings()
    private val autoMix = IosAutoMix(streams, scope) { id -> cache.analysis(id, downloadedAudio(id))?.structure }
    private val items = mutableListOf<GenericMediaItem>()
    private val order = mutableListOf<Int>()
    // A Play next track (or one moved right after the current one) keeps the slot after the current
    // track while later appends land elsewhere, as CrossfadeExoPlayerAdapter's pinnedNextItems does.
    private val pinnedNextItems = mutableSetOf<GenericMediaItem>()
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
    private val eightDAvailableFlow = MutableStateFlow(true)

    // Crossfade
    private var crossfadeEnabled = false
    private var crossfadeDurationMs = 5_000
    private var djCrossfadeEnabled = false
    private var skipCrossfadeInAlbum = false
    private var crossfadeJob: Job? = null
    private var fadingDeck: Deck? = null
    // The load a crossfade could not be set up for (next track unavailable or never ready): that
    // transition stays plain instead of retrying, and fetching the stream again, every tick.
    private var crossfadeGaveUpGeneration = -1L

    /**
     * Sound is leaving by AirPlay. AirPlay 2 carries one AVPlayer at a time: when the incoming deck starts,
     * the outgoing one is cut off mid-song while the new one fades in, so no crossfade starts on this route
     * (as Android skips it while casting). Refreshed by [publishOutputs] on every route change.
     */
    private var airPlayRoute = false
    private val metaRequested = mutableSetOf<String>()

    private var normalizeEnabled = false
    private var lastSilenceSeekAt = 0L
    private val analysisAskedAt = mutableMapOf<String, TimeSource.Monotonic.ValueTimeMark>()

    // Cast: while a receiver is connected the queue plays there and the local decks stay idle.
    private var remoteName: String? = null
    private val remoteActive get() = remoteName != null
    private var remoteEndHandled = false
    private var remoteStatusAt = TimeSource.Monotonic.markNow()

    /** One AVPlayer and what belongs to its current item. */
    private class Deck(
        val player: AVPlayer,
    ) {
        var processor: TrackAudioProcessor? = null

        // The processor's tap is on the item: effects apply, and a crossfade's volume runs inside it.
        var tapped = false
        var fadeGain = 1f
        var mediaId: String? = null
    }

    init {
        decks.forEach {
            it.player.automaticallyWaitsToMinimizeStalling = true
            // AirPlay as an audio route, streamed from here: a receiver can't open simpcache:// (video
            // AirPlay does not support a custom resource loader), and the taps (EQ, crossfade, 8D) only run on-device.
            it.player.allowsExternalPlayback = false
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
            IosCastHub.session.collect { name ->
                when {
                    name != null && remoteName == null -> enterRemote(name)
                    name == null && remoteName != null -> leaveRemote()
                }
            }
        }
        scope.launch {
            IosCastHub.status.collect { status ->
                if (!remoteActive) return@collect
                remoteStatusAt = TimeSource.Monotonic.markNow()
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
        }
        scope.launch {
            dataStore.normalizeVolume.collect {
                normalizeEnabled = it == DataStoreManager.TRUE
                decks.forEach { deck -> applyNormalization(deck) }
            }
        }
        observers += notifications.addObserverForName(AVPlayerItemDidPlayToEndTimeNotification, null,
            NSOperationQueue.mainQueue) { notification ->
            if (notification?.`object` == nativePlayer.currentItem) {
                when {
                    repeatMode == PlayerConstants.REPEAT_MODE_ONE -> {
                        // The item is already here (and cached): loop it in place and report it the way
                        // ExoPlayer does.
                        pendingSeekPosition = 0
                        nativePlayer.seekToTime(CMTimeMakeWithSeconds(0.0, 1000))
                        listeners.toList().forEach {
                            it.onMediaItemTransition(currentMediaItem, PlayerConstants.MEDIA_ITEM_TRANSITION_REASON_REPEAT)
                        }
                        applyPlayback()
                    }
                    hasNextMediaItem() -> next(PlayerConstants.MEDIA_ITEM_TRANSITION_REASON_AUTO)
                    else -> { playWhenReady = false; setState(PlayerConstants.STATE_ENDED) }
                }
            }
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
            NSOperationQueue.mainQueue) { audioSessionActive = false }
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
        val item = nativePlayer.currentItem
        when (item?.status) {
            AVPlayerItemStatusReadyToPlay -> if (state == PlayerConstants.STATE_BUFFERING) {
                setState(PlayerConstants.STATE_READY)
                setLoading(false)
                prefetchNext()
                applyPlayback()
            }
            AVPlayerItemStatusFailed -> if (state != PlayerConstants.STATE_IDLE) {
                fail(item.error?.localizedDescription ?: "Unable to play this stream")
            }
        }
        // A stall mid-track: AVPlayer wants to play but is waiting for data.
        if (state == PlayerConstants.STATE_READY) {
            setLoading(playWhenReady && nativePlayer.timeControlStatus == AVPlayerTimeControlStatusWaitingToPlayAtSpecifiedRate)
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
    private fun fail(message: String) {
        nativePlayer.pause()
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
            if (playWhenReady) IosCastHub.remote?.play() else IosCastHub.remote?.pause()
            return
        }
        if (playWhenReady) {
            if (activateAudio()) {
                currentDeck.processor?.markStarted()
                nativePlayer.playImmediatelyAtRate(playbackParameters.speed)
            } else {
                fail("Unable to activate the audio session")
            }
        } else {
            // Pausing mid-fade lands on the incoming track, as Android and Desktop do; a next track
            // still being cued (already playing, silent) is dropped.
            abortCrossfade()
            nativePlayer.pause()
        }
    }
    private fun applyVolumes() {
        decks.forEach { it.player.volume = volume * sleepFadeFactor * it.fadeGain }
    }

    private fun downloadedAudio(videoId: String) = audioDownloadPath(videoId).takeIf { fileSystem().exists(it) }

    /**
     * The item for [media] and whether its audio can be tapped (false for HLS). A download plays from
     * disk; a song goes through the cache; video and live play from their HLS URL.
     */
    private suspend fun createItem(media: GenericMediaItem, wantsVideo: Boolean): AVPlayerItem {
        if (wantsVideo) {
            IosVideoDownloads.localUrl(media.mediaId)?.let { return AVPlayerItem.playerItemWithURL(it) }
        }
        downloadedAudio(media.mediaId)?.let {
            repairFragmentedDurations(it)
            return AVPlayerItem.playerItemWithURL(NSURL.fileURLWithPath(it.toString()))
        }
        val uri = media.uri
        if (!wantsVideo && uri != null && uri.startsWith("file://")) {
            return AVPlayerItem.playerItemWithURL(NSURL.URLWithString(uri)!!)
        }
        if (!wantsVideo) {
            cache.completeFile(media.mediaId)?.let {
                return AVPlayerItem.playerItemWithAsset(cache.asset(media.mediaId, ""))
            }
        }
        val audio =
            if (wantsVideo) {
                null
            } else {
                withContext(Dispatchers.IO) {
                    streams.getStream(dataStore, media.mediaId, false, false, audioMimeType = "audio/mp4").filterNotNull().firstOrNull()
                }
            }
        if (audio != null && !audio.contains(".m3u8")) {
            return AVPlayerItem.playerItemWithAsset(cache.asset(media.mediaId, audio))
        }
        // HLS combines audio/video in a format AVFoundation can decode without the separate
        // WebM/Opus demuxing used by the Android and desktop engines.
        val muxed =
            audio ?: withContext(Dispatchers.IO) {
                streams.getStream(dataStore, media.mediaId, false, wantsVideo, muxed = true).filterNotNull().firstOrNull()
            }
        val url = muxed?.let { NSURL.URLWithString(it) } ?: error("No playable stream was returned")
        return AVPlayerItem.playerItemWithURL(url)
    }

    /**
     * Gives [deck] a processor for [item], its tap already on the item's audio track when the item
     * reaches the player. Added once the item was playing, the tap rebuilt its audio chain and cut the
     * sound for ~0.1 s at the start of every track and right after a crossfade's hand-over. HLS has no
     * audio track to tap and plays without effects.
     */
    private suspend fun prepareDeck(
        deck: Deck,
        item: AVPlayerItem,
        mediaId: String,
    ) {
        item.audioTimePitchAlgorithm = AVAudioTimePitchAlgorithmSpectral
        val processor = TrackAudioProcessor(audioSettings)
        deck.processor = processor
        deck.mediaId = mediaId
        deck.tapped = audioTrackOf(item)?.let { attachAudioTap(item, it, processor) } == true
        // Info, so it reaches the log file: whether EQ and effects can act on this track.
        Logger.i(TAG, "Audio tap for $mediaId: ${if (deck.tapped) "attached" else "no tappable audio track"}")
        applyNormalization(deck)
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

    /** Seeks exactly and returns once AVPlayer is there, so what plays next starts where it should. */
    private suspend fun awaitSeek(
        player: AVPlayer,
        positionMs: Long,
    ) {
        val exact = CMTimeMakeWithSeconds(0.0, 1000)
        withTimeoutOrNull(READY_TIMEOUT_MS) {
            suspendCancellableCoroutine<Unit> { continuation ->
                player.seekToTime(
                    CMTimeMakeWithSeconds(positionMs / 1000.0, 1000),
                    toleranceBefore = exact,
                    toleranceAfter = exact,
                    completionHandler = { _ -> continuation.resume(Unit) },
                )
            }
        }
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
        val deck = currentDeck
        deck.player.pause()
        deck.player.replaceCurrentItemWithPlayerItem(null)
        deck.fadeGain = 1f
        applyVolumes()
        setState(PlayerConstants.STATE_BUFFERING)
        setLoading(true)
        loadJob = scope.launch {
            try {
                val item = createItem(media, wantsVideo)
                ensureActive()
                if (request != generation) return@launch
                prepareDeck(deck, item, media.mediaId)
                if (request != generation) return@launch
                deck.player.replaceCurrentItemWithPlayerItem(item)
                if (pendingSeekPosition > 0) deck.player.seekToTime(CMTimeMakeWithSeconds(pendingSeekPosition / 1000.0, 1000))
                applyPlayback()
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (error: Exception) { if (request == generation) fail(error.message ?: "Playback failed") }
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
            val url = streams.getStream(dataStore, next.mediaId, false, false, audioMimeType = "audio/mp4").filterNotNull().firstOrNull()
            if (url != null && !url.contains(".m3u8")) cache.prefetch(next.mediaId, url)
        }
    }

    private fun applyNormalization(deck: Deck) {
        val processor = deck.processor ?: return
        val id = deck.mediaId ?: return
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

    private fun enterRemote(name: String) {
        val position = currentPosition
        abortCrossfade()
        decks.forEach { it.player.pause() }
        remoteName = name
        listeners.toList().forEach { it.onCastStateChanged(GenericCastState(isRemote = true, deviceName = name)) }
        if (currentMediaItem != null) remoteLoad(position)
    }

    private fun leaveRemote() {
        val position = currentPosition
        remoteName = null
        loadJob?.cancel()
        listeners.toList().forEach { it.onCastStateChanged(GenericCastState.NOT_CASTING) }
        // Back on this device where the receiver was, paused as Android leaves it.
        playWhenReady = false
        if (currentMediaItem != null) load(position)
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
        setState(PlayerConstants.STATE_BUFFERING)
        loadJob =
            scope.launch {
                try {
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
                    IosCastHub.remote?.load(
                        url = url,
                        contentType = contentType,
                        title = media.metadata.title.orEmpty(),
                        artist = media.metadata.artist.orEmpty(),
                        artworkUrl = media.metadata.artworkUri,
                        positionMs = position,
                        autoplay = playWhenReady,
                    )
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (error: Exception) {
                    if (request == generation) fail(error.message ?: "Cast failed")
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
        if (!crossfadeEnabled || crossfadeSuppressed || airPlayRoute || repeatMode == PlayerConstants.REPEAT_MODE_ONE) return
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
     * Gets the next track ready on the other deck and fades into it.
     *
     * The incoming track starts playing silent (cued in its tap, or at volume 0 without one) and the
     * hand-over waits until it is really sounding. Started at the hand-over, it stalled for 0.1–0.2 s
     * first, and that stall reached the whole app as a pause and a spinner in the middle of the blend.
     * Where the blend sits is worked out once the track is ready, not when the fade was asked for:
     * getting the next track ready takes seconds while the outgoing one keeps playing.
     */
    private fun startCrossfade(
        nextIndex: Int,
        plan: TransitionPlan?,
        durationMs: Long,
        speedRatio: Float,
        pitchRatio: Float,
    ) {
        val requestGeneration = generation
        val outgoing = currentDeck
        val incoming = otherDeck

        fun stillWanted() = requestGeneration == generation && playWhenReady && !released

        fun dropIncoming(giveUp: Boolean) {
            incoming.player.pause()
            incoming.player.replaceCurrentItemWithPlayerItem(null)
            incoming.processor = null
            incoming.tapped = false
            incoming.fadeGain = 1f
            applyVolumes()
            if (giveUp) crossfadeGaveUpGeneration = requestGeneration
        }
        crossfadeJob =
            scope.launch {
                val media = items.getOrNull(nextIndex) ?: return@launch
                val item =
                    try {
                        createItem(media, wantsVideo = false)
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (error: Exception) {
                        Logger.w(TAG, "Crossfade: next track unavailable, plain transition instead: ${error.message}")
                        crossfadeGaveUpGeneration = requestGeneration
                        return@launch
                    }
                if (requestGeneration != generation) return@launch
                prepareDeck(incoming, item, media.mediaId)
                if (requestGeneration != generation) return@launch
                // Silent until the fade starts: in its tap when it has one, by its volume when not.
                if (incoming.tapped) incoming.processor?.cue() else incoming.fadeGain = 0f
                applyVolumes()
                incoming.player.replaceCurrentItemWithPlayerItem(item)
                val waitStart = TimeSource.Monotonic.markNow()
                while (item.status != AVPlayerItemStatusReadyToPlay) {
                    if (item.status == AVPlayerItemStatusFailed || waitStart.elapsedNow().inWholeMilliseconds > READY_TIMEOUT_MS) {
                        Logger.w(TAG, "Crossfade: next track never got ready, plain transition instead")
                        dropIncoming(giveUp = true)
                        return@launch
                    }
                    delay(TICK_MS)
                }
                if (!stillWanted()) {
                    dropIncoming(giveUp = false)
                    return@launch
                }
                val placed = plan?.startingAt(currentPosition)
                val placedAt = TimeSource.Monotonic.markNow()
                if (plan != null && placed == null) {
                    // The window went by while the track got ready; a plain fade near the end takes over.
                    dropIncoming(giveUp = false)
                    return@launch
                }
                placed?.incomingStartMs?.takeIf { it > 0 }?.let { awaitSeek(incoming.player, it) }
                if (!stillWanted()) {
                    dropIncoming(giveUp = false)
                    return@launch
                }
                incoming.processor?.markStarted()
                incoming.player.playImmediatelyAtRate(playbackParameters.speed)
                val cueStart = TimeSource.Monotonic.markNow()
                while (incoming.player.timeControlStatus != AVPlayerTimeControlStatusPlaying &&
                    cueStart.elapsedNow().inWholeMilliseconds < CUE_TIMEOUT_MS
                ) {
                    delay(CUE_POLL_MS)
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
                val outgoingProcessor = outgoing.processor
                val incomingProcessor = incoming.processor
                if (djCrossfadeEnabled) {
                    outgoingProcessor?.djFilterType = BiquadFilter.FilterType.LOW_PASS
                    outgoingProcessor?.djCutoffHz = IosAutoMix.LPF_START_HZ
                    outgoingProcessor?.djFilterEnabled = true
                    incomingProcessor?.djFilterType = BiquadFilter.FilterType.HIGH_PASS
                    incomingProcessor?.djCutoffHz = IosAutoMix.HPF_START_HZ
                    incomingProcessor?.djFilterEnabled = true
                }
                // The ramps in the taps start before the listeners run, so their work cannot hold them up.
                if (outgoing.tapped) outgoingProcessor?.startFade(fadeMs, fadeIn = false)
                if (incoming.tapped) incomingProcessor?.startFade(fadeMs, fadeIn = true)
                val fadeStart = TimeSource.Monotonic.markNow()

                // Hand over: from here the incoming deck is "current", as Desktop does at the start of a fade.
                deckIndex = decks.indexOf(incoming)
                currentPlayerFlow.value = incoming.player
                fadingDeck = outgoing
                index = nextIndex
                currentMediaItem?.let { pinnedNextItems.remove(it) }
                setState(PlayerConstants.STATE_READY)
                listeners.toList().forEach { it.onCrossfadeStateChanged(true) }
                listeners.toList().forEach { it.onMediaItemTransition(currentMediaItem, PlayerConstants.MEDIA_ITEM_TRANSITION_REASON_AUTO) }

                // Left on the main thread: AVPlayer's rate, and the volume of a deck that has no tap.
                val speed = playbackParameters.speed
                val rampTempo = speedRatio != 1f || pitchRatio != 1f
                var outgoingRate = speed
                for (step in 0..FADE_STEPS) {
                    val wait = fadeMs * step / FADE_STEPS - fadeStart.elapsedNow().inWholeMilliseconds
                    if (wait > 0) delay(wait)
                    val progress = (fadeStart.elapsedNow().inWholeMilliseconds.toFloat() / fadeMs).coerceIn(0f, 1f)
                    val angle = progress * PI / 2
                    if (!outgoing.tapped || !incoming.tapped) {
                        if (!outgoing.tapped) outgoing.fadeGain = cos(angle).toFloat()
                        if (!incoming.tapped) incoming.fadeGain = sin(angle).toFloat()
                        applyVolumes()
                    }
                    if (rampTempo) {
                        val linear = (progress / IosAutoMix.BPM_RAMP_PORTION).coerceAtMost(1f)
                        val ramp = linear * linear * (3f - 2f * linear)
                        val rate = autoMix.quantize(autoMix.lerp(1f, speedRatio, ramp) * speed)
                        // Written only when it moves: every write makes AVPlayer apply its rate again.
                        if (rate != outgoingRate) {
                            outgoingRate = rate
                            outgoing.player.rate = rate
                        }
                        outgoingProcessor?.extraPitch = autoMix.quantize(autoMix.lerp(1f, pitchRatio, ramp))
                    }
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
        fading.player.pause()
        fading.player.replaceCurrentItemWithPlayerItem(null)
        fading.fadeGain = 1f
        fading.processor = null
        fading.tapped = false
        currentDeck.fadeGain = 1f
        currentDeck.processor?.let {
            it.endFade()
            it.djFilterEnabled = false
        }
        applyVolumes()
        listeners.toList().forEach { it.onCrossfadeStateChanged(false) }
        prefetchNext()
    }

    /**
     * Called before anything moves the queue or stops playback: a fade in progress ends, and a next
     * track still being prepared or cued (playing silent) is dropped.
     */
    private fun abortCrossfade() {
        if (fadingDeck != null) {
            finishCrossfadeNow()
        } else if (crossfadeJob?.isActive == true) {
            crossfadeJob?.cancel()
            crossfadeJob = null
            otherDeck.player.pause()
            otherDeck.player.replaceCurrentItemWithPlayerItem(null)
            otherDeck.processor = null
            otherDeck.tapped = false
            otherDeck.fadeGain = 1f
            applyVolumes()
        }
    }

    /** Identity order when shuffle is off; a fresh shuffle with the current track first when it is on. */
    private fun rebuildOrder() {
        pinnedNextItems.clear()
        order.clear()
        order.addAll(items.indices)
        if (shuffleModeEnabled) {
            order.shuffle()
            if (index in order) { order.remove(index); order.add(0, index) }
        }
    }

    /**
     * Puts the item just inserted at playlist index [at] into the play order without reshuffling the
     * rest. Shuffle off: the order is the playlist. Shuffle on: an append goes to a random slot after
     * the current track (skipping pinned Play next slots), an insert right after the current track
     * becomes the next one and is pinned, anything else rebuilds — CrossfadeExoPlayerAdapter's rules.
     */
    private fun insertIntoOrder(at: Int, currentBefore: Int, item: GenericMediaItem) {
        if (!shuffleModeEnabled) { order.clear(); order.addAll(items.indices); return }
        if (order.size != items.size - 1) { rebuildOrder(); return }
        for (i in order.indices) if (order[i] >= at) order[i]++
        val currentPos = order.indexOf(index)
        when {
            at == items.lastIndex -> {
                var firstOpen = currentPos + 1
                while (firstOpen < order.size && items.getOrNull(order[firstOpen]) in pinnedNextItems) firstOpen++
                order.add(kotlin.random.Random.nextInt(firstOpen, order.size + 1), at)
            }
            currentBefore >= 0 && at == currentBefore + 1 -> {
                order.add((currentPos + 1).coerceIn(0, order.size), at)
                pinnedNextItems.add(item)
            }
            else -> rebuildOrder()
        }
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
    private fun select(newIndex: Int, reason: Int, position: Long = 0) {
        if (newIndex !in items.indices) return
        abortCrossfade()
        index = newIndex
        currentMediaItem?.let { pinnedNextItems.remove(it) }
        listeners.toList().forEach { it.onMediaItemTransition(currentMediaItem, reason) }
        load(position)
    }
    private fun next(reason: Int) {
        nextIndexOrNull()?.let { select(it, reason) }
    }

    override fun play() = mutate {
        if (state == PlayerConstants.STATE_ENDED && nativePlayer.currentItem != null) {
            // A track parked at its end plays nothing; start it over, as Android and Desktop do.
            pendingSeekPosition = 0
            nativePlayer.seekToTime(CMTimeMakeWithSeconds(0.0, 1000))
            setState(PlayerConstants.STATE_READY)
        }
        playWhenReady = true
        if (nativePlayer.currentItem == null) prepare()
    }
    override fun pause() {
        playWhenReady = false
        // The sleep timer expects its attenuation to clear only after playback has paused.
        mutate { sleepFadeFactor = 1f }
    }
    override fun stop() = mutate {
        abortCrossfade()
        playWhenReady = false; loadJob?.cancel(); generation++; pendingSeekPosition = 0
        nativePlayer.replaceCurrentItemWithPlayerItem(null); setLoading(false); setState(PlayerConstants.STATE_IDLE)
    }
    override fun prepare() = mutate { if (index < 0 && items.isNotEmpty()) index = 0; if (nativePlayer.currentItem == null) load() }
    override fun seekTo(positionMs: Long) = mutate {
        if (remoteActive) {
            IosCastHub.remote?.seek(positionMs.coerceAtLeast(0))
            listeners.toList().forEach { it.onSeeked(positionMs.coerceAtLeast(0)) }
            return@mutate
        }
        // A fade lands on its incoming track; a next track still cued would hand over after the seek.
        abortCrossfade()
        val position = positionMs.coerceAtLeast(0)
        pendingSeekPosition = position
        nativePlayer.seekToTime(CMTimeMakeWithSeconds(position / 1000.0, 1000))
        listeners.toList().forEach { it.onSeeked(position) }
    }
    override fun seekTo(mediaItemIndex: Int, positionMs: Long) = mutate { select(mediaItemIndex, PlayerConstants.MEDIA_ITEM_TRANSITION_REASON_SEEK, positionMs) }
    override fun seekBack() = seekTo((currentPosition - 10_000).coerceAtLeast(0))
    override fun seekForward() = seekTo(if (duration > 0) (currentPosition + 10_000).coerceAtMost(duration) else currentPosition + 10_000)
    override fun seekToNext() = mutate { next(PlayerConstants.MEDIA_ITEM_TRANSITION_REASON_SEEK) }
    override fun seekToPrevious() { if (currentPosition > 3_000) seekTo(0) else seekToPreviousMediaItem() }
    override fun seekToPreviousMediaItem() = mutate {
        val target = order.getOrNull(order.indexOf(index) - 1)
            ?: if (repeatMode == PlayerConstants.REPEAT_MODE_ALL) order.lastOrNull() else null
        if (target != null) select(target, PlayerConstants.MEDIA_ITEM_TRANSITION_REASON_SEEK) else seekTo(0)
    }
    override fun setMediaItem(mediaItem: GenericMediaItem) = mutate { clearMediaItems(); addMediaItem(mediaItem) }
    override fun addMediaItem(mediaItem: GenericMediaItem) = mutate { addMediaItem(items.size, mediaItem) }
    override fun addMediaItem(index: Int, mediaItem: GenericMediaItem) = mutate {
        val wasEmpty = items.isEmpty()
        val at = index.coerceIn(0, items.size)
        val currentBefore = this.index
        items.add(at, mediaItem)
        if (this.index >= at) this.index++
        if (this.index < 0) this.index = 0
        if (wasEmpty) rebuildOrder() else insertIntoOrder(at, currentBefore, mediaItem)
        timeline()
        if (wasEmpty) listeners.toList().forEach {
            it.onMediaItemTransition(currentMediaItem, PlayerConstants.MEDIA_ITEM_TRANSITION_REASON_PLAYLIST_CHANGED)
        }
    }
    override fun removeMediaItem(index: Int) = removeMediaItems(index, index + 1) {}
    override fun removeMediaItems(fromIndex: Int, toIndex: Int, onRemoved: (List<String>) -> Unit) = mutate {
        if (fromIndex !in 0..items.size || toIndex !in fromIndex..items.size) { onRemoved(emptyList()); return@mutate }
        // A fade remembers nothing by position here, but its incoming track must not vanish under it.
        if (fadingDeck != null || crossfadeJob?.isActive == true) { onRemoved(emptyList()); return@mutate }
        val oldIndex = index
        val removedCurrent = oldIndex in fromIndex until toIndex
        val removedItems = items.subList(fromIndex, toIndex).toList()
        val removed = removedItems.map { it.mediaId }
        items.subList(fromIndex, toIndex).clear()
        pinnedNextItems.removeAll(removedItems.toSet())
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
    override fun moveShuffledItem(fromShuffledIndex: Int, toShuffledIndex: Int) = mutate {
        if (!shuffleModeEnabled || fromShuffledIndex !in order.indices || toShuffledIndex !in order.indices) return@mutate
        order.add(toShuffledIndex, order.removeAt(fromShuffledIndex))
        items.getOrNull(order[toShuffledIndex])?.let { moved ->
            if (toShuffledIndex == order.indexOf(index) + 1) pinnedNextItems.add(moved) else pinnedNextItems.remove(moved)
        }
        timeline()
    }
    override fun clearMediaItems() = mutate {
        stop(); items.clear(); order.clear(); pinnedNextItems.clear(); index = -1; timeline()
        listeners.toList().forEach { it.onMediaItemTransition(null, PlayerConstants.MEDIA_ITEM_TRANSITION_REASON_PLAYLIST_CHANGED) }
    }
    override fun replaceMediaItem(index: Int, mediaItem: GenericMediaItem) = mutate {
        if (index in items.indices) { items[index] = mediaItem; timeline() }
    }
    override fun getMediaItemAt(index: Int): GenericMediaItem? = items.getOrNull(index)
    override fun getCurrentMediaTimeLine(): List<GenericMediaItem> = order.mapNotNull(items::getOrNull)
    override fun getUnshuffledIndex(shuffledIndex: Int): Int = order.getOrElse(shuffledIndex) { -1 }
    override val isPlaying get() =
        if (remoteActive) IosCastHub.status.value.playing
        else nativePlayer.timeControlStatus == AVPlayerTimeControlStatusPlaying && nativePlayer.error == null
    override val currentPosition get() =
        if (remoteActive) {
            // The receiver reports its position now and then; carry it forward while it plays.
            val status = IosCastHub.status.value
            status.positionMs + if (status.playing) remoteStatusAt.elapsedNow().inWholeMilliseconds else 0L
        } else if (nativePlayer.currentItem?.status != AVPlayerItemStatusReadyToPlay) {
            // Still loading: where it will start, as ExoPlayer reports during preparation, not 0.
            pendingSeekPosition
        } else {
            secondsToMillis(CMTimeGetSeconds(nativePlayer.currentTime()))
        }
    override val duration get() =
        if (remoteActive) IosCastHub.status.value.durationMs
        else nativePlayer.currentItem?.let { secondsToMillis(CMTimeGetSeconds(it.duration)) } ?: 0L
    override val bufferedPosition get() = nativePlayer.currentItem?.loadedTimeRanges?.lastOrNull()?.let {
        val range = (it as NSValue).CMTimeRangeValue
        secondsToMillis(CMTimeGetSeconds(CMTimeRangeGetEnd(range)))
    } ?: 0L
    override val bufferedPercentage get() = if (duration > 0) (bufferedPosition * 100 / duration).toInt().coerceIn(0, 100) else 0
    override val currentMediaItem get() = items.getOrNull(index)
    override val currentMediaItemIndex get() = index
    override val mediaItemCount get() = items.size
    override val contentPosition get() = currentPosition
    override val playbackState get() = state
    override fun hasNextMediaItem() = index in items.indices && (order.indexOf(index) < order.lastIndex || repeatMode == PlayerConstants.REPEAT_MODE_ALL)
    override fun hasPreviousMediaItem() = order.indexOf(index) > 0 || (items.isNotEmpty() && repeatMode == PlayerConstants.REPEAT_MODE_ALL)
    override var shuffleModeEnabled = false
        set(value) { mutate { field = value; rebuildOrder(); listeners.toList().forEach { it.onShuffleModeEnabledChanged(value, getCurrentMediaTimeLine()) } } }
    override var repeatMode = PlayerConstants.REPEAT_MODE_OFF
        set(value) { mutate { field = value; listeners.toList().forEach { it.onRepeatModeChanged(value) } } }
    override var playWhenReady = false
        set(value) { mutate { field = value; applyPlayback() } }

    /** Speed is AVPlayer's rate (pitch kept by the spectral algorithm); pitch is shifted in the tap. */
    override var playbackParameters = GenericPlaybackParameters.DEFAULT
        set(value) {
            mutate {
                field = value
                audioSettings.pitch = value.pitch
                applyPlayback()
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

    override fun refreshAudioOutputs() = mutate { publishOutputs() }

    private fun publishOutputs() {
        val ports = AVAudioSession.sharedInstance().currentRoute.outputs.filterIsInstance<AVAudioSessionPortDescription>()
        airPlayRoute = ports.any { it.portType == AVAudioSessionPortAirPlay }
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
                    )
                }
    }

    override var crossfadeSuppressed = false
    override var albumTrackIds: Set<String> = emptySet()
    override var skipSilenceEnabled = false
    override fun addListener(listener: MediaPlayerListener) { listeners.add(listener) }
    override fun removeListener(listener: MediaPlayerListener) { listeners.remove(listener) }
    override fun release() = mutate {
        released = true; generation++; loadJob?.cancel(); crossfadeJob?.cancel()
        decks.forEach { it.player.pause(); it.player.replaceCurrentItemWithPlayerItem(null) }
        observers.forEach(notifications::removeObserver); observers.clear(); listeners.clear(); scope.cancel()
    }
    private fun secondsToMillis(seconds: Double): Long = if (seconds.isFinite() && seconds >= 0) (seconds * 1000).toLong() else 0L

    private companion object {
        const val TAG = "AvPlayerAdapter"
        const val TICK_MS = 100L
        const val FADE_STEPS = 50
        const val PREPARE_LEAD_MS = 1_500L
        const val PLAN_TOLERANCE_MS = 1_000L
        const val READY_TIMEOUT_MS = 8_000L

        // How long a cued next track may take to start sounding before the fade starts anyway.
        const val CUE_TIMEOUT_MS = 3_000L
        const val CUE_POLL_MS = 20L

        // Shortest fade worth running when little of the outgoing track is left.
        const val MIN_FADE_MS = 500L
        const val SILENCE_MIN_JUMP_MS = 300L
        const val SILENCE_SEEK_GUARD_MS = 500L
        const val ANALYSIS_RETRY_MS = 30_000L
        const val WAVEFORM_ATTEMPTS = 40
        const val WAVEFORM_RETRY_MS = 500L
    }
}
