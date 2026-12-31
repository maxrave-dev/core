package com.maxrave.data.connect

import com.maxrave.common.Config
import com.maxrave.domain.data.model.browse.album.Track
import com.maxrave.domain.data.model.connect.ConnectCommand
import com.maxrave.domain.data.model.connect.ConnectDevice
import com.maxrave.domain.data.model.connect.ConnectState
import com.maxrave.domain.data.model.connect.ConnectStatus
import com.maxrave.domain.data.model.connect.ConnectTrack
import com.maxrave.domain.manager.DataStoreManager
import com.maxrave.domain.mediaservice.handler.MediaPlayerHandler
import com.maxrave.domain.mediaservice.handler.PlayerEvent
import com.maxrave.domain.mediaservice.handler.PlaylistType
import com.maxrave.domain.mediaservice.handler.QueueData
import com.maxrave.domain.mediaservice.handler.RepeatState
import com.maxrave.domain.mediaservice.handler.SimpleMediaState
import com.maxrave.domain.repository.ConnectRepository
import com.maxrave.logger.Logger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.simpmusic.loginsync.connect.ConnectCrypto
import org.simpmusic.loginsync.connect.ConnectRelayClient
import kotlin.math.abs
import kotlin.time.Clock
import kotlin.time.TimeSource

private const val TAG = "Connect"

/**
 * SimpMusic Connect, the way Spotify Connect works: every device in the group reports what it is
 * playing, any device can drive any other, and playback can be handed from one to another.
 *
 * Written once in `commonMain` against [MediaPlayerHandler], the one interface Android's and the
 * Desktop's players share — the same route Listen Together's bridge takes.
 *
 * Nothing here mirrors one player onto another. A device only ever changes its own player because
 * another device asked it to, in a message addressed to it, so there is no echo to guard against.
 */
class ConnectRepositoryImpl(
    private val dataStore: DataStoreManager,
    private val handler: MediaPlayerHandler,
    private val client: ConnectRelayClient,
    private val scope: CoroutineScope,
) : ConnectRepository {
    private val _state = MutableStateFlow(ConnectState())
    override val state: StateFlow<ConnectState> = _state.asStateFlow()

    private val volume = ConnectVolume(handler)
    private val devices = mutableMapOf<String, ConnectDevice>()
    private val devicesLock = Mutex()
    private val online = mutableSetOf<String>()
    private val lastHeard = mutableMapOf<String, Long>()

    /** Kicks a state report out of the debounce early: seeks, and anything a command changed. */
    private val publishNow = MutableSharedFlow<Unit>(extraBufferCapacity = 8)
    private var key: ByteArray? = null
    private var started = false
    private var heartbeat: Job? = null

    init {
        start()
    }

    private fun start() {
        if (started) return
        started = true
        scope.launch { restore() }
        scope.launch { listen() }
        scope.launch { publishOnChange() }
        scope.launch { publishOnSeek() }
    }

    // ─────────────────────────── setup ───────────────────────────

    private suspend fun restore() {
        val deviceId =
            pref(ConnectPrefs.DEVICE_ID)
                ?: ConnectCrypto.newDeviceId().also { dataStore.putString(ConnectPrefs.DEVICE_ID, it) }
        val name = pref(ConnectPrefs.DEVICE_NAME) ?: connectDefaultDeviceName()
        val server = pref(ConnectPrefs.SERVER_URL) ?: ConnectPrefs.DEFAULT_SERVER_URL
        val code = pref(ConnectPrefs.CODE)?.let(ConnectCrypto::normalizeCode)
        _state.update { it.copy(selfId = deviceId, selfName = name, serverUrl = server) }
        connect(code)
    }

    private suspend fun pref(key: String): String? = dataStore.getString(key).first()?.takeIf { it.isNotBlank() }

    /** (Re)connects with the current settings, or goes offline when [code] is null. */
    private suspend fun connect(code: String?) {
        client.stop()
        heartbeat?.cancel()
        devicesLock.withLock {
            devices.clear()
            online.clear()
        }
        if (code == null) {
            key = null
            _state.update { it.copy(status = ConnectStatus.OFF, code = null, devices = emptyList()) }
            return
        }
        val server = _state.value.serverUrl
        _state.update {
            it.copy(
                code = ConnectCrypto.format(code),
                status = if (server.isBlank()) ConnectStatus.NO_SERVER else ConnectStatus.CONNECTING,
                devices = emptyList(),
            )
        }
        if (server.isBlank()) return
        // PBKDF2 is deliberately slow; keep it off the caller's thread.
        val derived = withContext(Dispatchers.Default) { ConnectCrypto.deriveKey(code) }
        key = derived
        client.start(server, derived, _state.value.selfId)
        heartbeat = scope.launch { heartbeat() }
    }

    override suspend fun createGroup(): String {
        val code = ConnectCrypto.newCode()
        joinGroup(code)
        return code
    }

    override suspend fun joinGroup(code: String): Boolean {
        val normalized = ConnectCrypto.normalizeCode(code) ?: return false
        dataStore.putString(ConnectPrefs.CODE, normalized)
        connect(normalized)
        return true
    }

    override suspend fun leaveGroup() {
        send(ConnectWire.Bye)
        delay(200) // let the goodbye leave before the socket does
        dataStore.putString(ConnectPrefs.CODE, "")
        connect(null)
    }

    override suspend fun setDeviceName(name: String) {
        val clean = name.trim().take(40).ifBlank { connectDefaultDeviceName() }
        dataStore.putString(ConnectPrefs.DEVICE_NAME, clean)
        _state.update { it.copy(selfName = clean) }
        publishNow.tryEmit(Unit)
    }

    override suspend fun setServerUrl(url: String) {
        val clean = url.trim()
        dataStore.putString(ConnectPrefs.SERVER_URL, clean)
        _state.update { it.copy(serverUrl = clean.ifBlank { ConnectPrefs.DEFAULT_SERVER_URL }) }
        connect(pref(ConnectPrefs.CODE)?.let(ConnectCrypto::normalizeCode))
    }

    // ─────────────────────────── outgoing ───────────────────────────

    override fun sendCommand(
        deviceId: String,
        command: ConnectCommand,
    ) {
        val wire =
            when (command) {
                is ConnectCommand.SetPlaying -> ConnectWire.Command(if (command.playing) ConnectWire.PLAY else ConnectWire.PAUSE)
                ConnectCommand.Next -> ConnectWire.Command(ConnectWire.NEXT)
                ConnectCommand.Previous -> ConnectWire.Command(ConnectWire.PREVIOUS)
                is ConnectCommand.Seek -> ConnectWire.Command(ConnectWire.SEEK, number = command.positionMs)
                is ConnectCommand.Volume -> ConnectWire.Command(ConnectWire.VOLUME, level = command.volume)
                is ConnectCommand.PlayIndex -> ConnectWire.Command(ConnectWire.PLAY_INDEX, number = command.index.toLong())
                ConnectCommand.ToggleShuffle -> ConnectWire.Command(ConnectWire.SHUFFLE)
                ConnectCommand.ToggleRepeat -> ConnectWire.Command(ConnectWire.REPEAT)
            }
        // Show the change straight away; the device's own report confirms or corrects it.
        scope.launch { optimistic(deviceId, command) }
        send(wire, to = deviceId)
    }

    override fun transfer(
        fromDeviceId: String,
        toDeviceId: String,
    ) {
        if (fromDeviceId == toDeviceId) return
        val self = _state.value.selfId
        if (fromDeviceId == self) {
            scope.launch { handOff(toDeviceId) }
        } else {
            send(ConnectWire.TransferTo(toDeviceId), to = fromDeviceId)
        }
    }

    override fun refresh() {
        send(ConnectWire.Query)
    }

    override fun playOn(
        deviceId: String,
        queue: QueueData.Data,
        index: Int,
        loadType: String,
    ) {
        val tracks = queue.listTracks
        if (index !in tracks.indices) return
        val start = (index - ConnectWire.HANDOFF_TRACKS_BEFORE).coerceAtLeast(0)
        val window = tracks.drop(start).take(ConnectWire.HANDOFF_MAX_TRACKS)
        val message =
            ConnectWire.Handoff(
                tracks = window.map { it.slim() },
                index = index - start,
                positionMs = 0L,
                playing = true,
                sentAt = now(),
                playlistName = queue.playlistName,
                playlistId = queue.playlistId,
                playlistType = queue.playlistType?.name,
                continuation = queue.continuation,
                loadType = loadType,
            )
        if (send(message, to = deviceId)) Logger.i(TAG, "Asked $deviceId to play ${tracks[index].videoId}")
    }

    private fun send(
        message: ConnectWire,
        to: String? = null,
    ): Boolean = client.send(ConnectWire.encode(message), to)

    private suspend fun ownState(): ConnectWire.State =
        withContext(Dispatchers.Main) {
            val item = handler.nowPlaying.value
            val control = handler.controlState.value
            val data = handler.queueData.value?.data
            val tracks = data?.listTracks.orEmpty()
            val index = handler.currentOrderIndex().coerceAtLeast(0)
            val offset = (index - ConnectWire.STATE_QUEUE_BEFORE).coerceAtLeast(0)
            val queueTrack = tracks.getOrNull(index)
            val track =
                if (item == null || item.mediaId.isBlank()) {
                    null
                } else {
                    WireTrack(
                        id = item.mediaId,
                        title = item.metadata.title.orEmpty(),
                        artist = item.metadata.artist.orEmpty(),
                        thumbnail = item.metadata.artworkUri ?: queueTrack?.thumbnails?.lastOrNull()?.url,
                        durationMs = handler.player.duration.coerceAtLeast(0L),
                    )
                }
            ConnectWire.State(
                name = _state.value.selfName,
                platform = connectPlatformName(),
                playing = track != null && handler.player.playWhenReady,
                track = track,
                positionMs = handler.player.currentPosition.coerceAtLeast(0L),
                durationMs = handler.player.duration.coerceAtLeast(0L),
                sentAt = now(),
                volume = volume.read(),
                shuffle = control.isShuffle,
                repeat =
                    when (control.repeatState) {
                        RepeatState.All -> 1
                        RepeatState.One -> 2
                        RepeatState.None -> 0
                    },
                queue = tracks.drop(offset).take(ConnectWire.STATE_QUEUE_SIZE).map { it.toWire() },
                queueOffset = offset,
                queueIndex = index,
            )
        }

    private suspend fun publish(to: String? = null) {
        if (!client.connected.value) return
        send(ownState(), to)
    }

    /** Reports whenever what another device would show for this one changes. */
    @OptIn(FlowPreview::class)
    private suspend fun publishOnChange() {
        val changes =
            combine(
                handler.nowPlaying.map { it?.mediaId },
                handler.controlState.map { Triple(it.isPlaying, it.isShuffle, it.repeatState) to it.volume },
                handler.queueData.map { q -> q?.data?.listTracks?.size to q?.data?.listTracks?.firstOrNull()?.videoId },
                _state.map { it.selfName },
            ) { a, b, c, d -> listOf(a, b, c, d) }.distinctUntilChanged().map { }
        merge(changes.debounce(PUBLISH_DEBOUNCE_MS), publishNow.debounce(COMMAND_DEBOUNCE_MS)).collect {
            runCatching { publish() }.onFailure { Logger.w(TAG, "Publish failed: ${it.message}") }
        }
    }

    /** A seek changes neither the track nor play/pause, so it is spotted from the progress ticks. */
    private suspend fun publishOnSeek() {
        var lastProgress = 0L
        var lastAt = 0L
        handler.simpleMediaState.collect { mediaState ->
            val progress = (mediaState as? SimpleMediaState.Progress)?.progress ?: return@collect
            val at = CLOCK.elapsedNow().inWholeMilliseconds
            val expected = lastProgress + if (handler.player.isPlaying) at - lastAt else 0L
            val jumped = lastAt != 0L && abs(progress - expected) > SEEK_DETECT_MS
            lastProgress = progress
            lastAt = at
            if (jumped) publishNow.tryEmit(Unit)
        }
    }

    /** Keeps positions honest and catches what has no flow, such as a phone's volume buttons. */
    private suspend fun heartbeat() {
        while (true) {
            delay(HEARTBEAT_MS)
            if (client.connected.value && online.isNotEmpty()) {
                runCatching { publish() }
            }
            pruneSilentDevices()
        }
    }

    // ─────────────────────────── incoming ───────────────────────────

    private suspend fun listen() {
        client.events.collect { event ->
            when (event) {
                is ConnectRelayClient.Event.Connected -> {
                    devicesLock.withLock {
                        online.clear()
                        online.addAll(event.peers)
                        devices.keys.retainAll(online)
                    }
                    _state.update { it.copy(status = ConnectStatus.ONLINE) }
                    emitDevices()
                    // Introduce ourselves and ask everyone already here to do the same.
                    publish()
                    send(ConnectWire.Query)
                }
                is ConnectRelayClient.Event.PeerJoined -> {
                    devicesLock.withLock { online.add(event.id) }
                    publish(to = event.id)
                }
                is ConnectRelayClient.Event.PeerLeft -> forget(event.id)
                is ConnectRelayClient.Event.Disconnected -> {
                    if (key != null && _state.value.status != ConnectStatus.OFF) {
                        _state.update { it.copy(status = ConnectStatus.CONNECTING) }
                    }
                }
                is ConnectRelayClient.Event.Message -> {
                    val message = ConnectWire.decode(event.payload)
                    if (message == null) {
                        Logger.w(TAG, "Unreadable message from ${event.from}")
                    } else {
                        runCatching { onMessage(event.from, message) }
                            .onFailure { Logger.e(TAG, "Failed to handle ${message::class.simpleName}: ${it.message}") }
                    }
                }
            }
        }
    }

    private suspend fun onMessage(
        from: String,
        message: ConnectWire,
    ) {
        when (message) {
            is ConnectWire.State -> remember(from, message)
            ConnectWire.Query -> publish(to = from)
            is ConnectWire.Command -> {
                apply(message)
                publishNow.tryEmit(Unit)
            }
            is ConnectWire.TransferTo -> handOff(message.target)
            is ConnectWire.Handoff -> takeOver(from, message)
            ConnectWire.Bye -> forget(from)
        }
    }

    private suspend fun remember(
        id: String,
        state: ConnectWire.State,
    ) {
        val now = now()
        // Clocks on two devices disagree by a little; trust the sender's age only within reason.
        val age = (now - state.sentAt).coerceIn(0L, MAX_TRUSTED_AGE_MS)
        val device =
            ConnectDevice(
                id = id,
                name = state.name,
                platform = state.platform,
                isPlaying = state.playing,
                track = state.track?.toDomain(),
                positionMs = state.positionMs,
                positionAtMs = now - age,
                durationMs = state.durationMs,
                volume = state.volume,
                shuffle = state.shuffle,
                repeat = state.repeat,
                queue = state.queue.map { it.toDomain() },
                queueOffset = state.queueOffset,
                queueIndex = state.queueIndex,
            )
        devicesLock.withLock {
            online.add(id)
            devices[id] = device
            lastHeard[id] = now
        }
        emitDevices()
    }

    private suspend fun forget(id: String) {
        devicesLock.withLock {
            online.remove(id)
            devices.remove(id)
            lastHeard.remove(id)
        }
        emitDevices()
    }

    /** A device that vanished without a goodbye (battery, network) stops being listed. */
    private suspend fun pruneSilentDevices() {
        val now = now()
        val stale =
            devicesLock.withLock {
                lastHeard.filterValues { now - it > SILENT_DEVICE_MS }.keys.toList()
            }
        stale.forEach { forget(it) }
    }

    private suspend fun emitDevices() {
        val list =
            devicesLock.withLock {
                devices.values.sortedWith(compareByDescending<ConnectDevice> { it.isPlaying }.thenBy { it.name.lowercase() })
            }
        _state.update { it.copy(devices = list) }
    }

    private suspend fun optimistic(
        id: String,
        command: ConnectCommand,
    ) {
        devicesLock.withLock {
            val device = devices[id] ?: return
            val now = now()
            devices[id] =
                when (command) {
                    is ConnectCommand.SetPlaying ->
                        device.copy(isPlaying = command.playing, positionMs = device.positionNow(now), positionAtMs = now)
                    is ConnectCommand.Seek -> device.copy(positionMs = command.positionMs, positionAtMs = now)
                    is ConnectCommand.Volume -> device.copy(volume = command.volume)
                    else -> device
                }
        }
        emitDevices()
    }

    /** Applies a command from another device to this one's player. Media3 wants the main thread. */
    private suspend fun apply(command: ConnectWire.Command) {
        Logger.i(TAG, "Remote command: ${command.action}")
        when (command.action) {
            ConnectWire.PLAY -> withContext(Dispatchers.Main) { if (!handler.player.playWhenReady) handler.player.play() }
            ConnectWire.PAUSE -> withContext(Dispatchers.Main) { if (handler.player.playWhenReady) handler.player.pause() }
            ConnectWire.NEXT -> withContext(Dispatchers.Main) { handler.onPlayerEvent(PlayerEvent.Next) }
            ConnectWire.PREVIOUS -> withContext(Dispatchers.Main) { handler.onPlayerEvent(PlayerEvent.Previous) }
            ConnectWire.SEEK -> withContext(Dispatchers.Main) { handler.player.seekTo(command.number.coerceAtLeast(0L)) }
            ConnectWire.VOLUME -> withContext(Dispatchers.Main) { volume.write(command.level) }
            ConnectWire.PLAY_INDEX ->
                withContext(Dispatchers.Main) {
                    val index = command.number.toInt()
                    val size = handler.queueData.value?.data?.listTracks?.size ?: 0
                    if (index in 0 until size) handler.playMediaItemInMediaSource(index)
                }
            ConnectWire.SHUFFLE -> withContext(Dispatchers.Main) { handler.onPlayerEvent(PlayerEvent.Shuffle) }
            ConnectWire.REPEAT -> withContext(Dispatchers.Main) { handler.onPlayerEvent(PlayerEvent.Repeat) }
            else -> Logger.w(TAG, "Unknown command ${command.action}")
        }
    }

    // ─────────────────────────── handoff ───────────────────────────

    /** Gives this device's playback to [target] and stops it here, as Spotify does. */
    private suspend fun handOff(target: String) {
        val handoff =
            withContext(Dispatchers.Main) {
                val tracks = handler.queueData.value?.data?.listTracks.orEmpty()
                val index = handler.currentOrderIndex()
                if (tracks.isEmpty() || index !in tracks.indices) return@withContext null
                val start = (index - ConnectWire.HANDOFF_TRACKS_BEFORE).coerceAtLeast(0)
                val window = tracks.drop(start).take(ConnectWire.HANDOFF_MAX_TRACKS)
                val data = handler.queueData.value?.data
                ConnectWire.Handoff(
                    tracks = window.map { it.slim() },
                    index = index - start,
                    positionMs = handler.player.currentPosition.coerceAtLeast(0L),
                    playing = true,
                    sentAt = now(),
                    playlistName = data?.playlistName,
                    playlistId = data?.playlistId,
                    playlistType = data?.playlistType?.name,
                    continuation = data?.continuation,
                )
            }
        if (handoff == null) {
            Logger.w(TAG, "Nothing to hand off to $target")
            return
        }
        if (send(handoff, to = target)) {
            Logger.i(TAG, "Handed playback to $target")
            withContext(Dispatchers.Main) { handler.player.pause() }
            publishNow.tryEmit(Unit)
        }
    }

    /** Takes over playback another device just gave away. */
    private suspend fun takeOver(
        from: String,
        handoff: ConnectWire.Handoff,
    ) {
        val track = handoff.tracks.getOrNull(handoff.index) ?: return
        Logger.i(TAG, "Taking over ${track.videoId} from $from at ${handoff.positionMs} ms")
        withContext(Dispatchers.Main) {
            handler.reset()
            handler.setQueueData(
                QueueData.Data(
                    listTracks = ArrayList(handoff.tracks),
                    firstPlayedTrack = track,
                    playlistId = handoff.playlistId,
                    playlistName = handoff.playlistName,
                    playlistType =
                        handoff.playlistType
                            ?.let { name -> PlaylistType.entries.firstOrNull { it.name == name } }
                            ?: PlaylistType.PLAYLIST,
                    continuation = handoff.continuation,
                ),
            )
            handler.loadMediaItem(track, handoff.loadType ?: Config.PLAYLIST_CLICK, handoff.index)
        }
        // The position is applied once the track is really loaded: a seek into a player that has
        // not prepared it yet is dropped, and the song would start from the top.
        val loaded =
            withTimeoutOrNull(LOAD_TIMEOUT_MS) {
                while (true) {
                    val ready =
                        withContext(Dispatchers.Main) {
                            handler.nowPlaying.value?.mediaId == track.videoId && handler.player.duration > 0
                        }
                    if (ready) break
                    delay(100)
                }
            } != null
        if (!loaded) {
            Logger.w(TAG, "Handoff track did not load in time; it plays from the start")
            return
        }
        val travelled = (now() - handoff.sentAt).coerceIn(0L, MAX_TRUSTED_AGE_MS)
        val target = handoff.positionMs + if (handoff.playing) travelled else 0L
        withContext(Dispatchers.Main) {
            if (target > RESUME_THRESHOLD_MS) handler.player.seekTo(target)
            if (!handoff.playing) handler.player.pause()
        }
        publishNow.tryEmit(Unit)
    }

    // ─────────────────────────── mapping ───────────────────────────

    private fun Track.toWire(): WireTrack =
        WireTrack(
            id = videoId,
            title = title,
            artist = artists?.joinToString(", ") { it.name }.orEmpty(),
            thumbnail = thumbnails?.lastOrNull()?.url,
            durationMs = (durationSeconds?.toLong() ?: 0L) * 1000L,
        )

    /** One thumbnail and no feedback tokens: a handoff has 64 KB for the whole queue. */
    private fun Track.slim(): Track = copy(thumbnails = thumbnails?.takeLast(1), feedbackTokens = null)

    private fun WireTrack.toDomain(): ConnectTrack =
        ConnectTrack(
            videoId = id,
            title = title,
            artist = artist,
            thumbnail = thumbnail,
            durationMs = durationMs,
        )

    private fun now(): Long = Clock.System.now().toEpochMilliseconds()

    private companion object {
        val CLOCK = TimeSource.Monotonic.markNow()
        const val PUBLISH_DEBOUNCE_MS = 400L
        const val COMMAND_DEBOUNCE_MS = 250L
        const val HEARTBEAT_MS = 15_000L
        const val SILENT_DEVICE_MS = 50_000L
        const val SEEK_DETECT_MS = 2_500L
        const val MAX_TRUSTED_AGE_MS = 5_000L
        const val LOAD_TIMEOUT_MS = 20_000L
        const val RESUME_THRESHOLD_MS = 1_500L
    }
}
