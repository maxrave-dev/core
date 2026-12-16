package com.maxrave.data.scrobble

import com.maxrave.data.dataStore.createLocalDataStore
import com.maxrave.data.scrobble.ScrobbleQueue.Service
import com.maxrave.domain.data.entities.SongEntity
import com.maxrave.domain.manager.DataStoreManager
import com.maxrave.logger.Logger
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.simpmusic.lastfm.LastfmOutcome
import org.simpmusic.lastfm.LastfmScrobble
import org.simpmusic.lastfm.LastfmTrack
import org.simpmusic.lastfm.MAX_SCROBBLE_BATCH
import org.simpmusic.lastfm.isLastfmAvailable
import org.simpmusic.lastfm.scrobble
import org.simpmusic.lastfm.scrobbleBatch
import org.simpmusic.lastfm.updateNowPlaying
import org.simpmusic.listenbrainz.ListenBrainzOutcome
import org.simpmusic.listenbrainz.ListenBrainzTrack
import org.simpmusic.listenbrainz.MAX_IMPORT_BATCH
import org.simpmusic.listenbrainz.submitImport
import org.simpmusic.listenbrainz.submitListen
import org.simpmusic.listenbrainz.submitPlayingNow
import kotlin.time.Clock
import kotlin.time.ExperimentalTime

private const val TAG = "Scrobbler"

/**
 * Decides when a play becomes a scrobble, and sends it to every service the user is signed in to
 * (Last.fm, ListenBrainz). Each service is sent to on its own, so one failing never holds back the other.
 *
 * This lives in `commonMain` rather than in either player handler because Android and Desktop run
 * completely separate handlers — the Discord integration is duplicated across both, and duplicating
 * the scrobble rules too would mean two places to get the thresholds wrong. ListenBrainz asks for the
 * same rule as Last.fm (half the track or 4 minutes), so one threshold serves both.
 */
class Scrobbler(
    private val dataStoreManager: DataStoreManager,
    /** Called once per play when it becomes a scrobble, whether or not any service is signed in. */
    private val onListened: (videoId: String) -> Unit = {},
) {
    /** Below this a track is never scrobbled, per Last.fm's rules. */
    private val minimumTrackSeconds = 30

    /** A play this long counts even if the track is much longer. */
    private val scrobbleAfterSeconds = 240

    private val mutex = Mutex()

    // shortcut: built here rather than injected because each player handler makes exactly one
    // Scrobbler, so there is one per process, which is what DataStore requires of a file. A second
    // Scrobbler in the same process would need this moved into a Koin single.
    private val queue = ScrobbleQueue(createLocalDataStore("scrobble_queue"))

    /** One send per service at a time, so the queue is never read and sent twice. */
    private val lastfmSend = Mutex()
    private val listenBrainzSend = Mutex()

    private var currentVideoId: String? = null
    private var currentSong: SongEntity? = null
    private var currentDurationSeconds: Int = 0
    private var startedAtEpochSeconds: Long = 0
    private var scrobbled: Boolean = false

    private suspend fun lastfmSessionKeyOrNull(): String? {
        if (!isLastfmAvailable()) return null
        if (dataStoreManager.lastfmScrobbleEnabled.first() != DataStoreManager.TRUE) return null
        return dataStoreManager.lastfmSessionKey.first().takeIf { it.isNotEmpty() }
    }

    private suspend fun listenBrainzTokenOrNull(): String? {
        if (dataStoreManager.listenBrainzScrobbleEnabled.first() != DataStoreManager.TRUE) return null
        return dataStoreManager.listenBrainzToken.first().takeIf { it.isNotEmpty() }
    }

    /**
     * Called when playback moves to a track.
     *
     * The timestamp is taken here, at the start of the play, because that is what both
     * `track.scrobble` and ListenBrainz's `listened_at` expect — see the note on Last.fm's [scrobble].
     */
    @OptIn(ExperimentalTime::class)
    suspend fun onTrackStarted(song: SongEntity) {
        mutex.withLock {
            if (currentVideoId == song.videoId) return
            currentVideoId = song.videoId
            currentSong = song
            currentDurationSeconds = song.durationSeconds
            startedAtEpochSeconds = Clock.System.now().epochSeconds
            scrobbled = false
        }

        coroutineScope {
            launch {
                val sessionKey = lastfmSessionKeyOrNull() ?: return@launch
                val track = song.toLastfmTrack()
                when (val outcome = updateNowPlaying(sessionKey, track)) {
                    is LastfmOutcome.Ok -> Logger.d(TAG, "Last.fm now playing: ${track.artist} - ${track.track}")
                    is LastfmOutcome.Ignored ->
                        Logger.w(TAG, "Last.fm now playing ignored (${outcome.code}): ${outcome.message}")
                    is LastfmOutcome.Error -> handleLastfmError(outcome, "track.updateNowPlaying")
                }
            }
            launch {
                val token = listenBrainzTokenOrNull() ?: return@launch
                val track = song.toListenBrainzTrack()
                handleListenBrainz(submitPlayingNow(token, track), track, "playing_now")
            }
        }
    }

    /**
     * Called as playback advances.
     *
     * Cheap to call on every progress tick: once [scrobbled] is set the whole thing is a field read,
     * and the threshold check happens before any suspending work.
     */
    suspend fun onProgress(positionMs: Long) {
        val song: SongEntity
        val startedAt: Long
        mutex.withLock {
            if (scrobbled) return
            if (currentDurationSeconds <= minimumTrackSeconds) return
            val threshold = minOf(currentDurationSeconds / 2, scrobbleAfterSeconds)
            if (positionMs / 1000 < threshold) return
            // Claim the scrobble before suspending so a second progress tick cannot send it twice.
            scrobbled = true
            song = currentSong ?: return
            startedAt = startedAtEpochSeconds
        }
        onListened(song.videoId)

        val pending = song.toPendingScrobble(startedAt)
        coroutineScope {
            launch {
                val sessionKey = lastfmSessionKeyOrNull() ?: return@launch
                val account = dataStoreManager.lastfmUsername.first()
                lastfmSend.withLock {
                    // Cached plays go first, as Last.fm's scrobbling guide asks; while they cannot be
                    // sent, this one would not get through either, so it joins them.
                    if (!flushLastfm(sessionKey, account)) {
                        queue.add(Service.LASTFM, account, pending)
                        return@withLock
                    }
                    val track = song.toLastfmTrack()
                    when (val outcome = scrobble(sessionKey = sessionKey, track = track, startedAtEpochSeconds = startedAt)) {
                        is LastfmOutcome.Ok -> Logger.d(TAG, "Last.fm scrobbled: ${track.artist} - ${track.track}")
                        is LastfmOutcome.Ignored ->
                            // Codes 1 and 2 mean Last.fm filtered the artist or track name, which is how bad
                            // metadata surfaces — worth a loud log rather than a silent drop.
                            Logger.w(TAG, "Last.fm scrobble ignored (${outcome.code}): ${outcome.message}")
                        is LastfmOutcome.Error -> {
                            if (outcome.isWorthRetrying) {
                                queue.add(Service.LASTFM, account, pending)
                                Logger.w(TAG, "Last.fm scrobble kept for later (${outcome.code}): ${outcome.message}")
                            }
                            handleLastfmError(outcome, "track.scrobble")
                        }
                    }
                }
            }
            launch {
                val token = listenBrainzTokenOrNull() ?: return@launch
                val account = dataStoreManager.listenBrainzUsername.first()
                listenBrainzSend.withLock {
                    if (!flushListenBrainz(token, account)) {
                        queue.add(Service.LISTENBRAINZ, account, pending)
                        return@withLock
                    }
                    val track = song.toListenBrainzTrack()
                    val outcome = submitListen(token, track, startedAt)
                    if (outcome is ListenBrainzOutcome.Error && outcome.retryable) {
                        queue.add(Service.LISTENBRAINZ, account, pending)
                        Logger.w(TAG, "ListenBrainz listen kept for later: ${outcome.message}")
                    }
                    handleListenBrainz(outcome, track, "single")
                }
            }
        }
    }

    /**
     * Sends Last.fm the plays it missed, oldest first, 50 at a time. False while they still cannot
     * be sent (offline, Last.fm down, the session rejected); a batch Last.fm calls malformed is
     * dropped, since sending it again would fail the same way.
     */
    private suspend fun flushLastfm(
        sessionKey: String,
        account: String,
    ): Boolean {
        while (true) {
            val batch = queue.pending(Service.LASTFM, account).take(MAX_SCROBBLE_BATCH)
            if (batch.isEmpty()) return true
            val outcome = scrobbleBatch(sessionKey, batch.map { it.toLastfmScrobble() })
            if (outcome is LastfmOutcome.Error) {
                handleLastfmError(outcome, "track.scrobble (${batch.size} cached)")
                if (outcome.isWorthRetrying || outcome.needsReauth) return false
            }
            queue.dropFirst(Service.LASTFM, batch.size)
            Logger.i(TAG, "Last.fm: sent ${batch.size} cached scrobbles")
        }
    }

    /** [flushLastfm] for ListenBrainz, as `import` submissions. */
    private suspend fun flushListenBrainz(
        token: String,
        account: String,
    ): Boolean {
        while (true) {
            val batch = queue.pending(Service.LISTENBRAINZ, account).take(MAX_IMPORT_BATCH)
            if (batch.isEmpty()) return true
            val outcome = submitImport(token, batch.map { it.toListenBrainzTrack() to it.startedAtEpochSeconds })
            when (outcome) {
                is ListenBrainzOutcome.Ok -> Logger.i(TAG, "ListenBrainz: sent ${batch.size} cached listens")
                is ListenBrainzOutcome.InvalidToken -> {
                    handleListenBrainz(outcome, batch.first().toListenBrainzTrack(), "import")
                    return false
                }
                is ListenBrainzOutcome.Error -> {
                    Logger.e(TAG, "ListenBrainz import of ${batch.size} failed: ${outcome.message}")
                    if (outcome.retryable) return false
                }
            }
            queue.dropFirst(Service.LISTENBRAINZ, batch.size)
        }
    }

    /** Forgets the current track, so the next play of the same song scrobbles again. */
    suspend fun reset() {
        mutex.withLock {
            currentVideoId = null
            currentSong = null
            currentDurationSeconds = 0
            scrobbled = false
        }
    }

    /**
     * A dead session key is the one error worth acting on: the user revoked access on last.fm, and
     * every later call would fail the same way. Clearing it puts the settings entry back to "log
     * in" instead of silently doing nothing forever.
     */
    private suspend fun handleLastfmError(
        error: LastfmOutcome.Error,
        method: String,
    ) {
        Logger.e(TAG, "Last.fm $method failed (${error.code}): ${error.message}")
        if (error.needsReauth) {
            Logger.e("Auth", "Last.fm: session rejected (code ${error.code}), signing out — the user must log in again")
            dataStoreManager.setLastfmSession(sessionKey = "", username = "")
        }
    }

    /** Same idea as [handleLastfmError]: a 401 means the token was reset on listenbrainz.org. */
    private suspend fun handleListenBrainz(
        outcome: ListenBrainzOutcome,
        track: ListenBrainzTrack,
        listenType: String,
    ) {
        when (outcome) {
            is ListenBrainzOutcome.Ok -> Logger.d(TAG, "ListenBrainz $listenType: ${track.artist} - ${track.track}")
            is ListenBrainzOutcome.Error -> Logger.e(TAG, "ListenBrainz $listenType failed: ${outcome.message}")
            is ListenBrainzOutcome.InvalidToken -> {
                Logger.e("Auth", "ListenBrainz: token rejected (401), signing out — the user must paste a new token")
                dataStoreManager.setListenBrainzSession(token = "", username = "")
            }
        }
    }
}

/** No network (-1), or Last.fm offline, unavailable or rate limiting: the play is fine, the moment was not. */
private val LastfmOutcome.Error.isWorthRetrying: Boolean get() = code == -1 || retryable

private fun SongEntity.toPendingScrobble(startedAtEpochSeconds: Long): PendingScrobble =
    PendingScrobble(
        artist = artistName?.firstOrNull().orEmpty(),
        track = title,
        album = albumName,
        albumArtist = artistName?.firstOrNull(),
        durationSeconds = durationSeconds,
        videoId = videoId,
        startedAtEpochSeconds = startedAtEpochSeconds,
    )

private fun PendingScrobble.toLastfmScrobble(): LastfmScrobble =
    LastfmScrobble(
        track = LastfmTrack(artist = artist, track = track, album = album, albumArtist = albumArtist, durationSeconds = durationSeconds),
        startedAtEpochSeconds = startedAtEpochSeconds,
    )

private fun PendingScrobble.toListenBrainzTrack(): ListenBrainzTrack =
    ListenBrainzTrack(artist = artist, track = track, album = album, durationSeconds = durationSeconds, videoId = videoId)

/**
 * Last.fm takes a single artist name, not SimpMusic's list.
 *
 * The first entry is the primary artist — and since the parser now keeps only the first group of
 * the subtitle column, it is an artist rather than an album name or a view count.
 */
private fun SongEntity.toLastfmTrack(): LastfmTrack =
    LastfmTrack(
        artist = artistName?.firstOrNull().orEmpty(),
        track = title,
        album = albumName,
        albumArtist = artistName?.firstOrNull(),
        durationSeconds = durationSeconds,
    )

/** ListenBrainz takes one artist credit too; the primary artist, as for Last.fm. */
private fun SongEntity.toListenBrainzTrack(): ListenBrainzTrack =
    ListenBrainzTrack(
        artist = artistName?.firstOrNull().orEmpty(),
        track = title,
        album = albumName,
        durationSeconds = durationSeconds,
        videoId = videoId,
    )
