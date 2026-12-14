@file:OptIn(kotlinx.cinterop.UnsafeNumber::class)

package com.maxrave.data.player

import com.maxrave.ktorext.network.answerProxyChallenge
import com.maxrave.ktorext.network.appProxySignature
import com.maxrave.ktorext.network.applyAppProxy
import platform.Foundation.NSURLAuthenticationChallenge
import platform.Foundation.NSURLCredential
import platform.Foundation.NSURLSession
import platform.Foundation.NSURLSessionAuthChallengeDisposition
import platform.Foundation.NSURLSessionAuthChallengePerformDefaultHandling
import platform.Foundation.NSURLSessionConfiguration
import platform.Foundation.NSURLSessionTask
import platform.Foundation.NSURLSessionTaskDelegateProtocol
import platform.darwin.NSObject
import kotlin.concurrent.AtomicReference
import kotlin.time.Duration.Companion.minutes
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * The URL session for requests the app makes outside Ktor (audio cache, lock-screen artwork): the
 * shared session while no proxy is set, otherwise one session carrying the proxy saved in Settings,
 * made again when the proxy changes; the one it replaces is invalidated a minute later. Secure DNS
 * needs nothing here: on iOS it is process-wide.
 */
internal object AppUrlSession {
    private val cached = AtomicReference<Pair<String, NSURLSession>?>(null)
    private val delegate = ProxyAccountDelegate()

    fun current(): NSURLSession {
        val signature = appProxySignature()
        if (signature.isEmpty()) return NSURLSession.sharedSession
        cached.value?.let { (cachedSignature, session) -> if (cachedSignature == signature) return session }
        val configuration = NSURLSessionConfiguration.defaultSessionConfiguration
        configuration.applyAppProxy()
        val session = NSURLSession.sessionWithConfiguration(configuration, delegate, null)
        val replaced = cached.getAndSet(signature to session)?.second
        // A session with a delegate lives until it is invalidated. Not at once: a caller may hold it
        // for the instant before it makes its task, and a task on an invalidated session raises an
        // exception. Its requests still running finish first (finishTasksAndInvalidate).
        if (replaced != null) {
            MainScope().launch {
                delay(1.minutes)
                replaced.finishTasksAndInvalidate()
            }
        }
        return session
    }
}

/**
 * Answers an HTTP proxy's request for the account saved in Settings, which only iOS 16 sessions are
 * asked (see `answerProxyChallenge`); every other challenge gets the system's default handling.
 * Tasks made with a completion handler still bring their challenges here.
 */
internal class ProxyAccountDelegate : NSObject(), NSURLSessionTaskDelegateProtocol {
    override fun URLSession(
        session: NSURLSession,
        task: NSURLSessionTask,
        didReceiveChallenge: NSURLAuthenticationChallenge,
        completionHandler: (NSURLSessionAuthChallengeDisposition, NSURLCredential?) -> Unit,
    ) {
        if (!answerProxyChallenge(didReceiveChallenge, completionHandler)) {
            completionHandler(NSURLSessionAuthChallengePerformDefaultHandling, null)
        }
    }
}
