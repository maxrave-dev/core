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

import platform.Foundation.NSNotificationCenter
import platform.Foundation.NSOperationQueue
import platform.UIKit.UIApplication
import platform.UIKit.UIApplicationDidEnterBackgroundNotification
import platform.UIKit.UIApplicationWillEnterForegroundNotification
import platform.UIKit.UIBackgroundTaskIdentifier
import platform.UIKit.UIBackgroundTaskInvalid
import platform.darwin.DISPATCH_TIME_NOW
import platform.darwin.NSObjectProtocol
import platform.darwin.dispatch_after
import platform.darwin.dispatch_get_main_queue
import platform.darwin.dispatch_time

/**
 * Asks iOS for background time when the app leaves the screen while casting to a LAN receiver, and
 * ends the session itself just before that time runs out, as Metrolist's iOS cast does: a suspended
 * app can neither serve the receiver nor move the queue on.
 */
internal actual class CastBackgroundHold actual constructor() {
    private val center = NSNotificationCenter.defaultCenter
    private var observers = emptyList<NSObjectProtocol>()
    private var task: UIBackgroundTaskIdentifier = UIBackgroundTaskInvalid

    // Bumped on every return to the foreground, so a timer armed before it does nothing.
    private var round = 0

    actual fun begin(onExpire: () -> Unit) {
        end()
        observers =
            listOf(
                center.addObserverForName(UIApplicationDidEnterBackgroundNotification, null, NSOperationQueue.mainQueue) { _ ->
                    if (task == UIBackgroundTaskInvalid) {
                        val armed = ++round
                        var fired = false
                        val fireOnce = {
                            if (!fired && armed == round) {
                                fired = true
                                onExpire()
                            }
                        }
                        // If iOS cuts the time short and expires first, the session is ended from here
                        // too (the switcher's teardown is idempotent), then the task is given back.
                        task =
                            UIApplication.sharedApplication.beginBackgroundTaskWithExpirationHandler {
                                fireOnce()
                                finishTask()
                            }
                        // The session is ended while there is still time for the receiver's Stop and the
                        // proxy's close to go out, not in the expiration handler, which must return at once.
                        val leadSeconds = (UIApplication.sharedApplication.backgroundTimeRemaining - END_LEAD_SECONDS).coerceIn(0.0, MAX_WAIT_SECONDS)
                        dispatch_after(dispatch_time(DISPATCH_TIME_NOW, (leadSeconds * 1e9).toLong()), dispatch_get_main_queue()) {
                            if (task != UIBackgroundTaskInvalid) fireOnce()
                        }
                    }
                },
                center.addObserverForName(UIApplicationWillEnterForegroundNotification, null, NSOperationQueue.mainQueue) { _ ->
                    round++
                    finishTask()
                },
            )
    }

    actual fun end() {
        round++
        observers.forEach { center.removeObserver(it) }
        observers = emptyList()
        finishTask()
    }

    private fun finishTask() {
        if (task == UIBackgroundTaskInvalid) return
        UIApplication.sharedApplication.endBackgroundTask(task)
        task = UIBackgroundTaskInvalid
    }
}

private const val END_LEAD_SECONDS = 10.0

// backgroundTimeRemaining reads huge until iOS starts counting; never wait longer than this.
private const val MAX_WAIT_SECONDS = 25.0
