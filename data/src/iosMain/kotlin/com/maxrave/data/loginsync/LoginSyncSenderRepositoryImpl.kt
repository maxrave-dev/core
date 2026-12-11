package com.maxrave.data.loginsync

import com.maxrave.domain.data.model.loginsync.DesktopInfo
import com.maxrave.domain.data.model.loginsync.LoginSyncException
import com.maxrave.domain.data.model.loginsync.LoginSyncService
import com.maxrave.domain.repository.LoginSyncSenderRepository
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.job
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.simpmusic.loginsync.LoginSyncClient
import org.simpmusic.loginsync.LoginSyncInvite
import org.simpmusic.loginsync.LoginSyncTransportException
import kotlin.concurrent.Volatile

/** iOS: turns this device's sign-ins into a payload and hands it to the loginSync service. */
internal class LoginSyncSenderRepositoryImpl(
    private val store: LoginSyncStore,
    private val client: LoginSyncClient,
) : LoginSyncSenderRepository {
    // The coroutine running connect(). A newer scan or disconnect() cancels it, which also stops its
    // retry and its request, so a superseded hello never leaves its address in the client's session
    // (send() would then post the new code's payload to the old computer) or reports an error.
    @Volatile
    private var connectJob: Job? = null

    // One connect() at a time: the next one starts only once a cancelled one has unwound.
    private val connecting = Mutex()

    override suspend fun signedInServices(): List<LoginSyncService> = store.signedIn()

    override fun isInvite(qrText: String): Boolean = LoginSyncInvite.parse(qrText) != null

    override suspend fun connect(qrText: String): DesktopInfo {
        val invite = LoginSyncInvite.parse(qrText) ?: throw LoginSyncException(LoginSyncException.Reason.FAILED, "not a login code")
        val job = currentCoroutineContext().job
        connectJob?.takeIf { it !== job }?.cancel()
        connectJob = job
        try {
            return connecting.withLock {
                val device =
                    transport {
                        retryThroughLocalNetworkAlert({ it is LoginSyncTransportException && it.kind == LoginSyncTransportException.Kind.UNREACHABLE }) {
                            client.connect(invite)
                        }
                    }
                DesktopInfo(device.name, device.os)
            }
        } finally {
            if (connectJob === job) connectJob = null
        }
    }

    override suspend fun send(services: Set<LoginSyncService>): List<LoginSyncService> {
        val payload = loginSyncJson.encodeToString(LoginBundle.serializer(), store.bundle(services)).encodeToByteArray()
        val reply = transport { client.send(payload) }
        val ack = loginSyncJson.decodeFromString(LoginSyncAck.serializer(), reply.decodeToString())
        return ack.services.mapNotNull { name -> LoginSyncService.entries.firstOrNull { it.name == name } }
    }

    override fun disconnect() {
        connectJob?.cancel()
        connectJob = null
        client.disconnect()
    }

    private inline fun <T> transport(block: () -> T): T =
        try {
            block()
        } catch (e: LoginSyncTransportException) {
            val reason =
                when (e.kind) {
                    LoginSyncTransportException.Kind.UNREACHABLE -> LoginSyncException.Reason.UNREACHABLE
                    LoginSyncTransportException.Kind.REFUSED -> LoginSyncException.Reason.CODE_EXPIRED
                    LoginSyncTransportException.Kind.FAILED -> LoginSyncException.Reason.FAILED
                }
            throw LoginSyncException(reason, e.detail)
        }
}
