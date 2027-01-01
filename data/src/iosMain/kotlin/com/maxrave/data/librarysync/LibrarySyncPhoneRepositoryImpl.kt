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

package com.maxrave.data.librarysync

import kotlin.concurrent.Volatile
import platform.UIKit.UIDevice
import com.maxrave.data.db.MusicDatabase
import com.maxrave.data.db.SyncDao
import com.maxrave.data.loginsync.LoginBundle
import com.maxrave.data.loginsync.LoginSyncAck
import com.maxrave.data.loginsync.LoginSyncStore
import com.maxrave.data.loginsync.loginSyncJson
import com.maxrave.data.loginsync.retryThroughLocalNetworkAlert
import com.maxrave.domain.data.model.librarysync.LibrarySyncException
import com.maxrave.domain.data.model.librarysync.LibrarySyncProblem
import com.maxrave.domain.data.model.librarysync.LibrarySyncState
import com.maxrave.domain.data.model.librarysync.PendingSettings
import com.maxrave.domain.data.model.librarysync.SyncPeer
import com.maxrave.domain.data.model.loginsync.DesktopInfo
import com.maxrave.domain.data.model.loginsync.LoginSyncService
import com.maxrave.domain.repository.LibrarySyncPhoneRepository
import com.maxrave.logger.Logger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import org.simpmusic.loginsync.LocatedDesktop
import org.simpmusic.loginsync.PairedSyncClient
import org.simpmusic.loginsync.PairedSyncException
import org.simpmusic.loginsync.PairedTarget
import org.simpmusic.loginsync.PhoneHello
import org.simpmusic.loginsync.SyncPairInvite
import org.simpmusic.loginsync.keyFromHex

private const val TAG = "LibrarySync"

// A round is drained in batches of SYNC_BATCH; this caps one run at ~25 000 changes each way. The
// rest goes in the next run.
private const val MAX_BATCHES = 50
private const val UNPAIR_TIMEOUT_MS = 8_000L

/**
 * The phone's side of library sync: drives every round. Changes made while the computer is away wait
 * in `sync_change` and go out the next time it is found, wherever its address is by then.
 */
internal class LibrarySyncPhoneRepositoryImpl(
    private val prefs: SyncPrefs,
    private val engine: SyncEngine,
    private val dao: SyncDao,
    private val settings: SyncedSettings,
    private val loginStore: LoginSyncStore,
    private val database: MusicDatabase,
    private val client: PairedSyncClient,
) : LibrarySyncPhoneRepository {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    // One round at a time; unpairing waits for the one in flight, so nothing lands after it.
    private val rounds = Mutex()

    private val _state = MutableStateFlow(LibrarySyncState())
    override val state: StateFlow<LibrarySyncState> = _state.asStateFlow()

    private val _pendingSettings = MutableStateFlow<PendingSettings?>(null)
    override val pendingSettings: StateFlow<PendingSettings?> = _pendingSettings.asStateFlow()

    // Between reach() and pair(): the QR and the address that answered it.
    @Volatile
    private var pendingInvite: SyncPairInvite? = null

    @Volatile
    private var pendingHost: String? = null

    // The coroutine running reach(). A newer scan or cancelPairing() cancels it, which also stops its
    // retry and its request, so a superseded hello never writes the pending fields or reports an error.
    @Volatile
    private var reachJob: Job? = null

    // One reach() at a time: the next one starts only once a cancelled one has unwound.
    private val reaching = Mutex()

    init {
        scope.launch {
            prefs.state.collect { saved ->
                _state.update { state ->
                    state.copy(
                        peers = listOfNotNull(saved.desktop?.let { SyncPeer(it.desktopId, it.name, it.os, saved.lastSyncAt) }),
                        lastSyncAt = saved.lastSyncAt,
                    )
                }
                _pendingSettings.value =
                    saved.pendingSettings?.let { PendingSettings(saved.pendingSettingsFrom.orEmpty(), it.changedAt, it.values.size, it.values.keys.toList()) }
            }
        }
    }

    // ===== Pairing =====

    override fun isPairingCode(qrText: String): Boolean = SyncPairInvite.parse(qrText) != null

    override suspend fun reach(qrText: String): DesktopInfo {
        val invite = SyncPairInvite.parse(qrText) ?: throw LibrarySyncException(LibrarySyncProblem.FAILED, "not a sync pairing code")
        requireLocalNetwork()
        val job = currentCoroutineContext().job
        reachJob?.takeIf { it !== job }?.cancel()
        reachJob = job
        try {
            return reaching.withLock {
                val (host, desktop) =
                    transport {
                        retryThroughLocalNetworkAlert({ it is PairedSyncException && it.kind == PairedSyncException.Kind.UNREACHABLE }) {
                            client.pairHello(invite, phoneHello())
                        }
                    }
                pendingInvite = invite
                pendingHost = host
                DesktopInfo(desktop.name, desktop.os)
            }
        } finally {
            if (reachJob === job) reachJob = null
        }
    }

    override suspend fun pair(): SyncPeer {
        val invite = pendingInvite ?: throw LibrarySyncException(LibrarySyncProblem.FAILED, "no computer reached")
        val host = checkNotNull(pendingHost)
        val grant = transport { client.pair(invite, host, phoneHello()) }
        rounds.withLock {
            prefs.update {
                it.copy(
                    desktop =
                        PairedDesktop(
                            desktopId = grant.desktopId,
                            name = grant.name,
                            os = grant.os,
                            keyHex = grant.keyHex,
                            port = grant.port,
                            preferredHost = host,
                            hosts = (listOf(host) + grant.addresses).distinct(),
                        ),
                    lastServerSeq = 0,
                    pendingSettings = null,
                    pendingSettingsFrom = null,
                )
            }
            engine.startPhoneOutbox()
        }
        // Clears only this pairing's code: by now the sheet may have been closed and another code
        // scanned, and cancelPairing() here would drop that scan's code or cancel its reach().
        if (pendingInvite === invite) {
            pendingInvite = null
            pendingHost = null
        }
        scope.launch { syncNow() }
        return SyncPeer(grant.desktopId, grant.name, grant.os)
    }

    override fun cancelPairing() {
        reachJob?.cancel()
        reachJob = null
        pendingInvite = null
        pendingHost = null
    }

    // ===== Rounds =====

    /** Never throws: what went wrong lands in [state] for the screen to explain. */
    // Runs in this repository's own scope and only waits on it here, so a caller that goes away (an
    // activity rotating, a worker stopped) does not cut a round off halfway.
    override suspend fun syncNow() = scope.launch { round() }.join()

    // A round already running is the round the caller wanted.
    private suspend fun round() {
        if (!rounds.tryLock()) return
        try {
            val desktop = prefs.current().desktop ?: return
            if (!hasLocalNetwork()) return problem(LibrarySyncProblem.NEEDS_LOCAL_NETWORK_PERMISSION)
            _state.update { it.copy(syncing = true) }
            try {
                val target = desktop.toTarget()
                val at = locate(target) ?: return
                for (batch in 0 until MAX_BATCHES) {
                    val request = engine.nextRequest(first = batch == 0)
                    val body = syncJson.encodeToString(SyncRequest.serializer(), request).encodeToByteArray()
                    val reply = syncJson.decodeFromString(SyncResponse.serializer(), client.sync(target, at, body).decodeToString())
                    val more = engine.applyReply(request, reply, desktop.name) { backupBeforeMerge(database, prefs) }
                    if (!more) break
                }
                _state.update { it.copy(problem = null, problemDetail = null) }
            } catch (e: PairedSyncException) {
                Logger.e(TAG, "round failed: ${e.kind}", e)
                when (e.kind) {
                    // locate() proved this is the paired computer; a 403 from it means it no longer holds our key.
                    // A 403 is not proof by itself: it also comes from another machine that took the
                    // address meanwhile. Only the computer's own sealed "removed" answer counts.
                    PairedSyncException.Kind.REFUSED -> {
                        if (client.locate(desktop.toTarget())?.revoked == true) {
                            forget()
                            problem(LibrarySyncProblem.REVOKED)
                        } else {
                            problem(LibrarySyncProblem.FAILED, e.detail)
                        }
                    }

                    PairedSyncException.Kind.UNREACHABLE -> {
                        problem(LibrarySyncProblem.UNREACHABLE, e.detail)
                    }

                    else -> {
                        problem(LibrarySyncProblem.FAILED, e.detail)
                    }
                }
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                Logger.e(TAG, "round failed", e)
                problem(LibrarySyncProblem.FAILED, e.message)
            } finally {
                _state.update { it.copy(syncing = false) }
            }
        } finally {
            rounds.unlock()
        }
    }

    /** Finds the computer, remembers where it answered, and handles being told this phone was removed. */
    private suspend fun locate(target: PairedTarget): LocatedDesktop? {
        val at = client.locate(target)
        if (at == null) {
            problem(LibrarySyncProblem.UNREACHABLE)
            return null
        }
        if (at.revoked) {
            forget()
            problem(LibrarySyncProblem.REVOKED)
            return null
        }
        prefs.update { saved ->
            val desktop = saved.desktop ?: return@update saved
            saved.copy(desktop = desktop.copy(port = at.port, hosts = (listOf(at.host) + at.addresses).distinct()))
        }
        return at
    }

    // ===== Leaving =====

    override suspend fun unpairAll() {
        rounds.withLock {
            val desktop = prefs.current().desktop ?: return
            // Best effort: a computer that is away keeps this phone listed until the user removes it
            // there; its rounds are over either way, since this phone forgets the key.
            withTimeoutOrNull(UNPAIR_TIMEOUT_MS) {
                try {
                    val target = desktop.toTarget()
                    client.locate(target)?.takeIf { !it.revoked }?.let { client.unpair(target, it) }
                } catch (e: Exception) {
                    if (e is CancellationException) throw e
                    Logger.e(TAG, "unpair: computer not told", e)
                }
            }
            forget()
            _state.update { it.copy(problem = null, problemDetail = null) }
        }
    }

    private suspend fun forget() {
        prefs.update { it.copy(desktop = null, lastServerSeq = 0, pendingSettings = null, pendingSettingsFrom = null) }
        dao.clearChanges()
    }

    // ===== Settings and sign-ins =====

    override suspend fun applyPendingSettings() = settings.applyPending()

    override suspend fun dismissPendingSettings() = settings.dismissPending()

    override suspend fun sendLogins(services: Set<LoginSyncService>): List<LoginSyncService> {
        val desktop = prefs.current().desktop ?: throw LibrarySyncException(LibrarySyncProblem.FAILED, "not paired")
        requireLocalNetwork()
        val target = desktop.toTarget()
        val at =
            transport { client.locate(target) } ?: throw LibrarySyncException(LibrarySyncProblem.UNREACHABLE, null)
        if (at.revoked) {
            forget()
            throw LibrarySyncException(LibrarySyncProblem.REVOKED, null)
        }
        val payload = loginSyncJson.encodeToString(LoginBundle.serializer(), loginStore.bundle(services)).encodeToByteArray()
        val reply = transport { client.logins(target, at, payload) }
        val ack = loginSyncJson.decodeFromString(LoginSyncAck.serializer(), reply.decodeToString())
        return ack.services.mapNotNull { name -> LoginSyncService.entries.firstOrNull { it.name == name } }
    }

    // ===== Helpers =====

    private suspend fun PairedDesktop.toTarget() =
        PairedTarget(
            desktopId = desktopId,
            phoneId = prefs.deviceId(),
            key = checkNotNull(keyHex.keyFromHex()),
            port = port,
            preferredHost = preferredHost,
            hosts = hosts,
        )

    private suspend fun phoneHello() =
        PhoneHello(
            phoneId = prefs.deviceId(),
            name = UIDevice.currentDevice.name,
            os = "iOS ${UIDevice.currentDevice.systemVersion}",
        )

    // iOS asks for local network access itself on the first connection (NSLocalNetworkUsageDescription)
    // and has no API to read the answer beforehand; a refusal shows up as an unreachable computer.
    private fun hasLocalNetwork(): Boolean = true

    private fun requireLocalNetwork() {
        if (!hasLocalNetwork()) throw LibrarySyncException(LibrarySyncProblem.NEEDS_LOCAL_NETWORK_PERMISSION, null)
    }

    private fun problem(
        problem: LibrarySyncProblem,
        detail: String? = null,
    ) = _state.update { it.copy(problem = problem, problemDetail = detail) }

    private inline fun <T> transport(block: () -> T): T =
        try {
            block()
        } catch (e: PairedSyncException) {
            val problem =
                when (e.kind) {
                    PairedSyncException.Kind.UNREACHABLE -> LibrarySyncProblem.UNREACHABLE
                    PairedSyncException.Kind.REVOKED -> LibrarySyncProblem.REVOKED
                    // An old pairing code, or a key the computer no longer holds.
                    PairedSyncException.Kind.REFUSED, PairedSyncException.Kind.FAILED -> LibrarySyncProblem.FAILED
                }
            throw LibrarySyncException(problem, e.detail)
        } catch (e: LibrarySyncException) {
            throw e
        } catch (e: Exception) {
            if (e is CancellationException) throw e
            // Ktor throws plain IO exceptions for a connection that never opened.
            throw LibrarySyncException(LibrarySyncProblem.UNREACHABLE, e.message)
        }
}
