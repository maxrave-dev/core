package com.maxrave.data.scrobble

import com.maxrave.domain.data.entities.SongEntity
import com.maxrave.domain.manager.DataStoreManager
import com.maxrave.logger.Logger
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.simpmusic.lastfm.LastfmOutcome
import org.simpmusic.lastfm.LastfmTrack
import org.simpmusic.lastfm.isLastfmAvailable
import org.simpmusic.lastfm.scrobble
import org.simpmusic.lastfm.updateNowPlaying
import org.simpmusic.listenbrainz.ListenBrainzOutcome
import org.simpmusic.listenbrainz.ListenBrainzTrack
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
) {
    /** Below this a track is never scrobbled, per Last.fm's rules. */
    private val minimumTrackSeconds = 30

    /** A play this long counts even if the track is much longer. */
    private val scrobbleAfterSeconds = 240

    private val mutex = Mutex()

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

        coroutineScope {
            launch {
                val sessionKey = lastfmSessionKeyOrNull() ?: return@launch
                val track = song.toLastfmTrack()
                when (val outcome = scrobble(sessionKey = sessionKey, track = track, startedAtEpochSeconds = startedAt)) {
                    is LastfmOutcome.Ok -> Logger.d(TAG, "Last.fm scrobbled: ${track.artist} - ${track.track}")
                    is LastfmOutcome.Ignored ->
                        // Codes 1 and 2 mean Last.fm filtered the artist or track name, which is how bad
                        // metadata surfaces — worth a loud log rather than a silent drop.
                        Logger.w(TAG, "Last.fm scrobble ignored (${outcome.code}): ${outcome.message}")
                    is LastfmOutcome.Error -> handleLastfmError(outcome, "track.scrobble")
                }
            }
            launch {
                val token = listenBrainzTokenOrNull() ?: return@launch
                val track = song.toListenBrainzTrack()
                handleListenBrainz(submitListen(token, track, startedAt), track, "single")
            }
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
