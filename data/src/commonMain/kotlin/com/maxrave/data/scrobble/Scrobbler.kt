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

package com.maxrave.data.scrobble

import com.maxrave.data.dataStore.createLocalDataStore
import com.maxrave.data.scrobble.ScrobbleQueue.Service
import com.maxrave.domain.data.entities.SongEntity
import com.maxrave.domain.manager.DataStoreManager
import com.maxrave.domain.manager.ListenBrainzSessionData
import com.maxrave.logger.Logger
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.CoroutineScope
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
import org.simpmusic.librefm.LibrefmOutcome
import org.simpmusic.librefm.LibrefmScrobble
import org.simpmusic.librefm.LibrefmTrack
import org.simpmusic.librefm.MAX_LIBREFM_BATCH
import org.simpmusic.librefm.librefmScrobble
import org.simpmusic.librefm.librefmUpdateNowPlaying
import org.simpmusic.listenbrainz.ListenBrainzOutcome
import org.simpmusic.listenbrainz.ListenBrainzTrack
import org.simpmusic.listenbrainz.MAX_IMPORT_BATCH
import org.simpmusic.listenbrainz.OFFICIAL_API_BASE
import org.simpmusic.listenbrainz.submitImport
import org.simpmusic.listenbrainz.submitListen
import org.simpmusic.listenbrainz.submitPlayingNow
import org.simpmusic.teal.TealAccount
import org.simpmusic.teal.TealOutcome
import org.simpmusic.teal.TealTrack
import org.simpmusic.teal.newTid
import org.simpmusic.teal.tealClearStatus
import org.simpmusic.teal.tealPutStatus
import org.simpmusic.teal.tealSubmitPlay
import kotlin.time.Clock
import kotlin.time.ExperimentalTime

private const val TAG = "Scrobbler"

/**
 * Decides when a play becomes a scrobble, and sends it to every service the user is signed in to
 * (Last.fm, ListenBrainz, Libre.fm, teal.fm). Each service is sent to on its own, so one failing never
 * holds back the others.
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

    // teal.fm's requests run here, off the player's progress tick, which must never wait on a network.
    private val tealScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    // shortcut: built here rather than injected because each player handler makes exactly one
    // Scrobbler, so there is one per process, which is what DataStore requires of a file. A second
    // Scrobbler in the same process would need this moved into a Koin single.
    private val queue = ScrobbleQueue(createLocalDataStore("scrobble_queue"))

    /** One send per service at a time, so the queue is never read and sent twice. */
    private val lastfmSend = Mutex()
    private val listenBrainzSend = Mutex()
    private val librefmSend = Mutex()
    private val tealSend = Mutex()

    /** teal.fm's one shared `self` status: every write and delete of it runs here, one after another. */
    private val tealStatus = Mutex()

    private var currentVideoId: String? = null
    private var currentSong: SongEntity? = null
    private var currentDurationSeconds: Int = 0
    private var startedAtEpochSeconds: Long = 0
    private var scrobbled: Boolean = false

    // teal.fm's rule for a track under two minutes is the whole track, judged when the play ends.
    private var tealTid: String? = null
    private var tealSent: Boolean = false
    private var listenedMs: Long = 0
    private var lastPositionMs: Long = -1
    private var wasPlaying: Boolean = false
    private val sentShortPlays = linkedSetOf<String>()

    // The play that was faded out by a crossfade; only that one is allowed the fade at its end.
    private var fadedOutTid: String? = null

    // The player thread also checks whether a fade-out is waiting when the user skips.
    @kotlin.concurrent.Volatile
    private var pendingFadeOut: EndedPlay? = null

    // Written under the mutex; visible to onSkipped on the player thread.
    @kotlin.concurrent.Volatile
    private var confirmAfterFade: EndedPlay? = null
    private var fadeInterrupted = false

    @kotlin.concurrent.Volatile
    private var fadeInterruptedVolatile = false

    // The play the user moved away from (Next, Previous, a queue pick): it did not end on its own.
    @kotlin.concurrent.Volatile
    private var skippedTid: String? = null

    /**
     * The user is leaving the current track (Next, Previous, a queue pick, a new list): for teal.fm a
     * short track counts only when it ends on its own. Called before the switch, from the player thread.
     */
    fun onSkipped() {
        skippedTid = tealTid
        if (pendingFadeOut != null || confirmAfterFade != null) fadeInterruptedVolatile = true
    }

    private suspend fun lastfmSessionKeyOrNull(): String? {
        if (!isLastfmAvailable()) return null
        if (dataStoreManager.lastfmScrobbleEnabled.first() != DataStoreManager.TRUE) return null
        return dataStoreManager.lastfmSessionKey.first().takeIf { it.isNotEmpty() }
    }

    /** Token, user and API base from one snapshot, so a send never pairs a token with another server. */
    private suspend fun listenBrainzSessionOrNull(): ListenBrainzSessionData? {
        if (dataStoreManager.listenBrainzScrobbleEnabled.first() != DataStoreManager.TRUE) return null
        return dataStoreManager.listenBrainzSession.first().takeIf { it.token.isNotEmpty() }
    }

    private suspend fun librefmSessionKeyOrNull(): String? {
        if (dataStoreManager.librefmScrobbleEnabled.first() != DataStoreManager.TRUE) return null
        return dataStoreManager.librefmSession.first().sessionKey.takeIf { it.isNotEmpty() }
    }

    private suspend fun tealAccountOrNull(): Pair<TealAccount, String>? {
        val session = dataStoreManager.tealSession.first()
        if (session.did.isEmpty() || session.appPassword.isEmpty() || session.pdsUrl.isEmpty()) return null
        return TealAccount(session.did, session.handle, session.pdsUrl) to session.appPassword
    }

    private suspend fun tealScrobbleOn(): Boolean = dataStoreManager.tealScrobbleEnabled.first() == DataStoreManager.TRUE

    private suspend fun tealStatusOn(): Boolean = dataStoreManager.tealStatusEnabled.first() == DataStoreManager.TRUE

    /**
     * Called when playback moves to a track.
     *
     * The timestamp is taken here, at the start of the play, because that is what both
     * `track.scrobble` and ListenBrainz's `listened_at` expect — see the note on Last.fm's [scrobble].
     */
    @OptIn(ExperimentalTime::class)
    suspend fun onTrackStarted(song: SongEntity) {
        val ended: EndedPlay?
        mutex.withLock {
            if (currentVideoId == song.videoId) return
            ended = endPlayLocked()
            if (ended?.fadedOut == true) {
                confirmAfterFade = null
                fadeInterrupted = false
                fadeInterruptedVolatile = false
                pendingFadeOut = ended
            }
            val now = Clock.System.now()
            currentVideoId = song.videoId
            currentSong = song
            currentDurationSeconds = song.durationSeconds
            startedAtEpochSeconds = now.epochSeconds
            scrobbled = false
            tealTid = newTid(now.toEpochMilliseconds() * 1000)
            tealSent = false
            listenedMs = 0
            lastPositionMs = -1
            // Unknown until the first tick: a track restored paused must not show as playing on teal.fm.
            wasPlaying = false
        }
        if (ended != null && !ended.fadedOut) finishShortTealPlay(ended)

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
                val session = listenBrainzSessionOrNull() ?: return@launch
                val track = song.toListenBrainzTrack()
                handleListenBrainz(submitPlayingNow(session.token, track, session.apiBase), track, "playing_now", session)
            }
            launch {
                val sessionKey = librefmSessionKeyOrNull() ?: return@launch
                val outcome = librefmUpdateNowPlaying(sessionKey, song.toLibrefmTrack())
                if (outcome is LibrefmOutcome.Error) handleLibrefmError(outcome, "track.updateNowPlaying")
            }
        }
    }

    /**
     * Called as playback advances.
     *
     * Cheap to call on every progress tick: once [scrobbled] is set the whole thing is a field read,
     * and the threshold check happens before any suspending work.
     */
    @OptIn(ExperimentalTime::class)
    suspend fun onProgress(
        positionMs: Long,
        isPlaying: Boolean = true,
    ) {
        val song: SongEntity
        val startedAt: Long
        val tid: String?
        var pauseChange: Boolean? = null
        var tealNow = false
        var wrapped: EndedPlay? = null
        var confirmedFadeOut: EndedPlay? = null
        val seeked: Boolean
        var claimScrobble = false
        mutex.withLock {
            // Repeat One: the same track starting over is a new play for teal.fm.
            val durationMs = currentDurationSeconds * 1000L
            if (durationMs > 0 && lastPositionMs >= durationMs - MAX_LISTENED_STEP_MS && positionMs in 0 until MAX_LISTENED_STEP_MS) {
                wrapped = endPlayLocked()
                tealTid = newTid(Clock.System.now().toEpochMilliseconds() * 1000)
                tealSent = false
                listenedMs = 0
                lastPositionMs = -1
            }
            // Listened time for teal.fm's short-track rule: only forward steps no longer than two
            // ticks count, so a seek never adds what was skipped.
            val step = if (wasPlaying && isPlaying && lastPositionMs >= 0) positionMs - lastPositionMs else 0L
            val advanced = step in 1..MAX_LISTENED_STEP_MS
            if (advanced) listenedMs += step
            seeked = step != 0L && !advanced
            if (pendingFadeOut != null && seeked) fadeInterrupted = true
            if (confirmAfterFade != null) {
                if (seeked) {
                    confirmAfterFade = null
                    fadeInterruptedVolatile = false
                } else if (advanced && !fadeInterruptedVolatile) {
                    confirmedFadeOut = confirmAfterFade
                    confirmAfterFade = null
                    fadeInterruptedVolatile = false
                }
            }
            lastPositionMs = positionMs
            if (wasPlaying != isPlaying) pauseChange = isPlaying
            wasPlaying = isPlaying
            // teal.fm counts a play past two minutes at the shared threshold; shorter ones wait for the end.
            if (!tealSent && currentDurationSeconds >= TEAL_SHORT_TRACK_SECONDS && reachedThreshold(positionMs)) {
                tealSent = true
                tealNow = true
            }
            song = currentSong ?: return
            startedAt = startedAtEpochSeconds
            tid = tealTid
            // Claimed here, with the track this position belongs to, before anything suspends.
            if (!scrobbled && reachedThreshold(positionMs)) {
                scrobbled = true
                claimScrobble = true
            }
        }
        tealScope.launch {
            confirmedFadeOut?.let { finishShortTealPlay(it) }
            wrapped?.let { finishShortTealPlay(it) }
            when (pauseChange) {
                true -> publishTealStatus(song, positionMs)
                false -> clearTealStatus()
                // A seek moves the end of the track, so the status's expiry is written again.
                null -> if (seeked && wasStatusShown()) publishTealStatus(song, positionMs)
            }
            if (tealNow && tid != null) sendTeal(song.toPendingScrobble(startedAt, tid))
            retryPendingTealClear()
            // Switching "Show what you're playing" off, or a delete that failed offline, is settled here.
            if (note(TEAL_STATUS_CID) != null && (!tealStatusOn() || note(TEAL_STATUS_PENDING_CLEAR) == DataStoreManager.TRUE)) {
                clearTealStatus()
            }
        }

        if (!claimScrobble) return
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
                val session = listenBrainzSessionOrNull() ?: return@launch
                val account = session.accountKey
                listenBrainzSend.withLock {
                    if (!flushListenBrainz(session)) {
                        queue.add(Service.LISTENBRAINZ, account, pending)
                        return@withLock
                    }
                    val track = song.toListenBrainzTrack()
                    val outcome = submitListen(session.token, track, startedAt, session.apiBase)
                    if (outcome is ListenBrainzOutcome.Error && outcome.retryable) {
                        queue.add(Service.LISTENBRAINZ, account, pending)
                        Logger.w(TAG, "ListenBrainz listen kept for later: ${outcome.message}")
                    }
                    handleListenBrainz(outcome, track, "single", session)
                }
            }
            launch {
                val sessionKey = librefmSessionKeyOrNull() ?: return@launch
                val account = dataStoreManager.librefmSession.first().username
                librefmSend.withLock {
                    if (!flushLibrefm(sessionKey, account)) {
                        queue.add(Service.LIBREFM, account, pending)
                        return@withLock
                    }
                    val outcome = librefmScrobble(sessionKey, listOf(LibrefmScrobble(song.toLibrefmTrack(), startedAt)))
                    if (outcome is LibrefmOutcome.Error) {
                        if (outcome.retryable) queue.add(Service.LIBREFM, account, pending)
                        handleLibrefmError(outcome, "track.scrobble")
                    }
                }
            }
        }
    }

    /**
     * Called when playback pauses or resumes. The progress tick stops while paused, so this is where
     * teal.fm's status is cleared on pause and written again on resume.
     */
    suspend fun onPlayingChanged(
        isPlaying: Boolean,
        positionMs: Long,
    ) {
        val song: SongEntity
        var ended: EndedPlay? = null
        mutex.withLock {
            if (!isPlaying) {
                if (pendingFadeOut != null) fadeInterrupted = true
                if (confirmAfterFade != null) {
                    confirmAfterFade = null
                    fadeInterruptedVolatile = false
                }
            }
            if (wasPlaying == isPlaying) return
            wasPlaying = isPlaying
            lastPositionMs = positionMs
            // The end of the queue never starts another track: the play is judged when it stops, and
            // only when it stopped at the very end (a pause a few seconds short is not an end).
            val durationMs = currentDurationSeconds * 1000L
            if (!isPlaying && durationMs > 0 && positionMs >= durationMs - END_OF_TRACK_MS) ended = endPlayLocked()
            song = currentSong ?: return
        }
        ended?.let { finishShortTealPlay(it) }
        if (isPlaying) publishTealStatus(song, positionMs) else clearTealStatus()
    }

    private suspend fun wasStatusShown(): Boolean = note(TEAL_STATUS_CID) != null

    // In the settings file, beside the teal.fm session, so logging out can take the status down first.
    private suspend fun note(key: String): String? = dataStoreManager.getString(key).first()?.takeIf { it.isNotEmpty() }

    private suspend fun setNote(
        key: String,
        value: String?,
    ) = dataStoreManager.putString(key, value.orEmpty())

    private fun reachedThreshold(positionMs: Long): Boolean {
        if (currentDurationSeconds <= minimumTrackSeconds) return false
        val threshold = minOf(currentDurationSeconds / 2, scrobbleAfterSeconds)
        return positionMs / 1000 >= threshold
    }

    private class EndedPlay(
        val song: SongEntity,
        val startedAt: Long,
        val tid: String,
        val listenedMs: Long,
        val lastPositionMs: Long,
        val fadedOut: Boolean,
        val skipped: Boolean,
    )

    /** A crossfade began: it fades out the current play, so that play's end comes a fade early. */
    suspend fun onCrossfadeStarted() {
        mutex.withLock { fadedOutTid = tealTid }
    }

    suspend fun onCrossfadeEnded() {
        val interrupted =
            mutex.withLock {
                val ended = pendingFadeOut ?: return
                val interrupted = fadeInterrupted || fadeInterruptedVolatile
                fadeInterrupted = false
                // A pause can land just after the adapter commits the incoming track.
                if (interrupted) fadeInterruptedVolatile = false else confirmAfterFade = ended
                pendingFadeOut = null
                interrupted
            }
        if (interrupted) {
            Logger.d(TAG, "teal.fm short play dropped after an interrupted crossfade")
        }
    }

    /** The current play as it stands, if it is a short track teal.fm has not been sent yet. Call under [mutex]. */
    private fun endPlayLocked(): EndedPlay? {
        val song = currentSong ?: return null
        val tid = tealTid ?: return null
        if (tealSent || song.durationSeconds !in 1 until TEAL_SHORT_TRACK_SECONDS) return null
        return EndedPlay(song, startedAtEpochSeconds, tid, listenedMs, lastPositionMs, fadedOut = fadedOutTid == tid, skipped = skippedTid == tid)
    }

    /**
     * teal.fm counts a track under two minutes only when it was heard to the end: both the last
     * position heard and the time listened must come within one tick, plus the fade that can hand over
     * before the last seconds, of the whole track. A skip stops short of that, so it never counts. The
     * fade is never longer than a third of the track, since the player skips crossfade on tracks
     * shorter than three fades.
     */
    private suspend fun finishShortTealPlay(ended: EndedPlay) {
        if (ended.skipped) return
        val durationMs = ended.song.durationSeconds * 1000L
        val crossfadeMs =
            if (ended.fadedOut && dataStoreManager.crossfadeEnabled.first() == DataStoreManager.TRUE) {
                dataStoreManager.crossfadeDuration.first().let { if (it == DataStoreManager.CROSSFADE_DURATION_AUTO) AUTO_CROSSFADE_MAX_MS else it.toLong() }
            } else {
                0L
            }
        val tolerance = MAX_LISTENED_STEP_MS + minOf(crossfadeMs, durationMs / 3)
        if (ended.lastPositionMs < durationMs - tolerance || ended.listenedMs < durationMs - tolerance) return
        // Claimed here, so the end of the queue, a pause at the end and the next track never send it twice.
        val claimed =
            mutex.withLock {
                if (tealTid == ended.tid) tealSent = true
                // By play id: a play judged at a pause is judged again when the next track starts.
                sentShortPlays.add(ended.tid).also { while (sentShortPlays.size > 16) sentShortPlays.remove(sentShortPlays.first()) }
            }
        if (claimed) sendTeal(ended.song.toPendingScrobble(ended.startedAt, ended.tid))
    }

    private suspend fun sendTeal(pending: PendingScrobble) {
        if (!tealScrobbleOn()) return
        val (account, password) = tealAccountOrNull() ?: return
        tealSend.withLock {
            if (!flushTeal(account, password)) {
                queue.add(Service.TEAL, account.did, pending)
                return@withLock
            }
            when (val outcome = tealSubmitPlay(account, password, pending.toTealTrack(), pending.startedAtEpochSeconds, pending.tid ?: return@withLock)) {
                is TealOutcome.Ok, TealOutcome.Superseded -> Logger.d(TAG, "teal.fm play: ${pending.artist} - ${pending.track}")
                TealOutcome.AuthFailed -> {
                    queue.add(Service.TEAL, account.did, pending)
                    Logger.e("Auth", "teal.fm: app password rejected, the user must log in again")
                }
                is TealOutcome.Error -> {
                    if (outcome.retryable) queue.add(Service.TEAL, account.did, pending)
                    Logger.e(TAG, "teal.fm play failed: ${outcome.message}")
                }
            }
        }
    }

    /** Writes this device's status for [song], ending when the track would. Cleared on pause, stop and switch-off. */
    @OptIn(ExperimentalTime::class)
    private suspend fun publishTealStatus(
        song: SongEntity,
        positionMs: Long,
    ) {
        if (!tealStatusOn()) {
            clearTealStatus()
            return
        }
        val (account, password) = tealAccountOrNull() ?: return
        tealStatus.withLock {
            val now = Clock.System.now().epochSeconds
            val remaining = (song.durationSeconds - positionMs / 1000).coerceAtLeast(30)
            when (val outcome = tealPutStatus(account, password, song.toPendingScrobble(now).toTealTrack(), now, now + remaining)) {
                is TealOutcome.Ok -> {
                    val session = dataStoreManager.tealSession.first()
                    if (session.did != account.did || !tealStatusOn()) {
                        // This write outlasted logout or switch-off; remember it if cleanup fails.
                        outcome.cid?.let { cid ->
                            when (runCatching { tealClearStatus(account, password, cid) }.getOrNull()) {
                                is TealOutcome.Ok, TealOutcome.Superseded -> Unit
                                else -> setNote(DataStoreManager.TEAL_PENDING_DELETE, "${account.did} $cid")
                            }
                        }
                        return@withLock
                    }
                    setNote(TEAL_STATUS_CID, outcome.cid)
                    setNote(TEAL_STATUS_PENDING_CLEAR, null)
                }
                else -> Logger.w(TAG, "teal.fm status not written: $outcome")
            }
        }
    }

    /**
     * Deletes the status this device wrote, and only that one: the delete is conditional on its CID,
     * so another device's newer status survives. Offline, it stays pending and is retried on the next
     * tick or track change, and counts as gone only once teal.fm confirms.
     */
    suspend fun clearTealStatus() {
        tealStatus.withLock {
            val cid = note(TEAL_STATUS_CID) ?: return
            val (account, password) = tealAccountOrNull() ?: return
            when (tealClearStatus(account, password, cid)) {
                is TealOutcome.Ok, TealOutcome.Superseded -> {
                    setNote(TEAL_STATUS_CID, null)
                    setNote(TEAL_STATUS_PENDING_CLEAR, null)
                }
                else -> setNote(TEAL_STATUS_PENDING_CLEAR, DataStoreManager.TRUE)
            }
        }
    }

    private suspend fun retryPendingTealClear() {
        if (note(TEAL_STATUS_PENDING_CLEAR) == DataStoreManager.TRUE) clearTealStatus()
        val pending = note(DataStoreManager.TEAL_PENDING_DELETE) ?: return
        val did = pending.substringBefore(' ')
        val cid = pending.substringAfter(' ', missingDelimiterValue = "")
        if (did.isEmpty() || cid.isEmpty()) return
        tealStatus.withLock {
            if (note(DataStoreManager.TEAL_PENDING_DELETE) != pending) return
            val (account, password) = tealAccountOrNull() ?: return
            if (account.did != did) return
            when (runCatching { tealClearStatus(account, password, cid) }.getOrNull()) {
                is TealOutcome.Ok, TealOutcome.Superseded -> {
                    if (note(DataStoreManager.TEAL_PENDING_DELETE) == pending) {
                        setNote(DataStoreManager.TEAL_PENDING_DELETE, null)
                    }
                }
                else -> Unit
            }
        }
    }

    /** [flushLastfm] for teal.fm: one record per request, each with the record key made for its play. */
    private suspend fun flushTeal(
        account: TealAccount,
        password: String,
    ): Boolean {
        retryPendingTealClear()
        while (true) {
            val next = queue.pending(Service.TEAL, account.did).firstOrNull() ?: return true
            val outcome = next.tid?.let { tealSubmitPlay(account, password, next.toTealTrack(), next.startedAtEpochSeconds, it) }
            when (outcome) {
                is TealOutcome.Error -> if (outcome.retryable) return false
                TealOutcome.AuthFailed -> return false
                else -> Unit
            }
            queue.dropFirst(Service.TEAL, 1)
        }
    }

    /** [flushLastfm] for Libre.fm. */
    private suspend fun flushLibrefm(
        sessionKey: String,
        account: String,
    ): Boolean {
        while (true) {
            val batch = queue.pending(Service.LIBREFM, account).take(MAX_LIBREFM_BATCH)
            if (batch.isEmpty()) return true
            val outcome = librefmScrobble(sessionKey, batch.map { LibrefmScrobble(it.toLibrefmTrack(), it.startedAtEpochSeconds) })
            if (outcome is LibrefmOutcome.Error) {
                handleLibrefmError(outcome, "track.scrobble (${batch.size} cached)")
                if (outcome.retryable || outcome.needsReauth) return false
            }
            queue.dropFirst(Service.LIBREFM, batch.size)
        }
    }

    private suspend fun handleLibrefmError(
        error: LibrefmOutcome.Error,
        method: String,
    ) {
        Logger.e(TAG, "Libre.fm $method failed (${error.code}): ${error.message}")
        if (error.needsReauth) {
            Logger.e("Auth", "Libre.fm: session rejected, signing out - the user must log in again")
            dataStoreManager.setLibrefmSession(sessionKey = "", username = "")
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

    /**
     * [flushLastfm] for ListenBrainz, as `import` submissions. A self-hosted server gets one listen per
     * request: Maloja 3.2.12 stops an import at a duplicate and still answers 200 ok, so a batch could
     * drop listens it never stored. A batch over the server's size limit (413) is halved; a single
     * listen still too large, or refused as bad data, leaves the queue with one error in the log.
     */
    private suspend fun flushListenBrainz(session: ListenBrainzSessionData): Boolean {
        var batchSize = if (session.apiBase == OFFICIAL_API_BASE) MAX_IMPORT_BATCH else 1
        while (true) {
            val batch = queue.pending(Service.LISTENBRAINZ, session.accountKey).take(batchSize)
            if (batch.isEmpty()) return true
            val outcome = submitImport(session.token, batch.map { it.toListenBrainzTrack() to it.startedAtEpochSeconds }, session.apiBase)
            when (outcome) {
                is ListenBrainzOutcome.Ok -> Logger.i(TAG, "ListenBrainz: sent ${batch.size} cached listens")
                is ListenBrainzOutcome.InvalidToken -> {
                    handleListenBrainz(outcome, batch.first().toListenBrainzTrack(), "import", session)
                    return false
                }
                is ListenBrainzOutcome.TooLarge -> {
                    if (batch.size > 1) {
                        batchSize = batch.size / 2
                        continue
                    }
                    Logger.e(TAG, "ListenBrainz: a cached listen is over the server's size limit, dropped: ${batch.first().artist} - ${batch.first().track}")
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
        val ended: EndedPlay?
        mutex.withLock {
            ended = endPlayLocked()
            currentVideoId = null
            currentSong = null
            currentDurationSeconds = 0
            scrobbled = false
            tealTid = null
            tealSent = false
            listenedMs = 0
            lastPositionMs = -1
            pendingFadeOut = null
            confirmAfterFade = null
            fadeInterrupted = false
            fadeInterruptedVolatile = false
        }
        ended?.let { finishShortTealPlay(it) }
        clearTealStatus()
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

    /**
     * Same idea as [handleLastfmError]: a 401 means the token was reset. It clears the session only
     * if it is still [session], so a late answer never signs out a server the user just switched to.
     */
    private suspend fun handleListenBrainz(
        outcome: ListenBrainzOutcome,
        track: ListenBrainzTrack,
        listenType: String,
        session: ListenBrainzSessionData,
    ) {
        when (outcome) {
            is ListenBrainzOutcome.Ok -> Logger.d(TAG, "ListenBrainz $listenType: ${track.artist} - ${track.track}")
            is ListenBrainzOutcome.Error -> Logger.e(TAG, "ListenBrainz $listenType failed: ${outcome.message}")
            is ListenBrainzOutcome.TooLarge -> Logger.e(TAG, "ListenBrainz $listenType refused as too large")
            is ListenBrainzOutcome.InvalidToken -> {
                Logger.e("Auth", "ListenBrainz: token rejected (401), signing out — the user must paste a new token")
                dataStoreManager.clearListenBrainzSessionIf(session.token, session.apiBase)
            }
        }
    }
}

/** No network (-1), or Last.fm offline, unavailable or rate limiting: the play is fine, the moment was not. */
private val LastfmOutcome.Error.isWorthRetrying: Boolean get() = code == -1 || retryable

private const val TEAL_SHORT_TRACK_SECONDS = 120
private const val MAX_LISTENED_STEP_MS = 10_000L

/** How close to its length a track must stop for a pause to count as its end. */
private const val END_OF_TRACK_MS = 2_000L
private const val AUTO_CROSSFADE_MAX_MS = 45_000L
private const val TEAL_STATUS_CID = DataStoreManager.TEAL_STATUS_CID
private const val TEAL_STATUS_PENDING_CLEAR = "teal_status_pending_clear"

/**
 * The queue key of a ListenBrainz account: the username alone for listenbrainz.org, exactly what
 * the queue stored before self-hosted servers, so plays queued by an older version keep their owner.
 */
private val ListenBrainzSessionData.accountKey: String
    get() = if (apiBase == OFFICIAL_API_BASE) username else "$apiBase|$username"

private fun SongEntity.toPendingScrobble(
    startedAtEpochSeconds: Long,
    tid: String? = null,
): PendingScrobble =
    PendingScrobble(
        artist = artistName?.firstOrNull().orEmpty(),
        track = title,
        album = albumName,
        albumArtist = artistName?.firstOrNull(),
        durationSeconds = durationSeconds,
        videoId = videoId,
        startedAtEpochSeconds = startedAtEpochSeconds,
        tid = tid,
        artists = artistName,
    )

private fun PendingScrobble.toTealTrack(): TealTrack =
    TealTrack(
        title = track,
        artists = artists?.filter { it.isNotBlank() }?.ifEmpty { null } ?: listOf(artist),
        album = album,
        durationSeconds = durationSeconds,
        videoId = videoId,
    )

private fun PendingScrobble.toLibrefmTrack(): LibrefmTrack =
    LibrefmTrack(artist = artist, track = track, album = album, albumArtist = albumArtist, durationSeconds = durationSeconds)

private fun SongEntity.toLibrefmTrack(): LibrefmTrack =
    LibrefmTrack(
        artist = artistName?.firstOrNull().orEmpty(),
        track = title,
        album = albumName,
        albumArtist = artistName?.firstOrNull(),
        durationSeconds = durationSeconds,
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
