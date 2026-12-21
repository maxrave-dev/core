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

@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class, kotlinx.cinterop.BetaInteropApi::class)

package com.maxrave.data.player

import com.maxrave.logger.Logger
import kotlinx.cinterop.ObjCSignatureOverride
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.suspendCancellableCoroutine
import platform.AVFoundation.AVAssetDownloadDelegateProtocol
import platform.AVFoundation.AVAssetDownloadTaskMinimumRequiredPresentationSizeKey
import platform.AVFoundation.AVAssetDownloadTask
import platform.AVFoundation.AVAssetDownloadURLSession
import platform.AVFoundation.AVURLAsset
import platform.Foundation.NSError
import platform.Foundation.NSFileManager
import platform.Foundation.NSHomeDirectory
import platform.Foundation.NSOperationQueue
import platform.Foundation.NSURL
import platform.Foundation.NSURLSession
import platform.Foundation.NSURLSessionConfiguration
import platform.Foundation.NSURLErrorCancelled
import platform.Foundation.NSURLSessionTask
import platform.Foundation.NSUUID
import platform.Foundation.NSUserDefaults
import platform.Foundation.NSValue
import platform.CoreGraphics.CGSizeMake
import platform.UIKit.valueWithCGSize
import platform.darwin.NSObject
import kotlin.coroutines.resume

/**
 * Offline video, Android's second download for a video track while "play video instead of audio" is on.
 * iOS plays YouTube video as HLS, and HLS is downloaded with AVAssetDownloadURLSession into a movie
 * package iOS manages; its location is kept relative to the home folder, which moves between installs.
 */
internal object IosVideoDownloads {
    private const val IDENTIFIER = "com.maxrave.simpmusic.video-downloads"
    private const val KEY_PREFIX = "videoDownload."

    // Keyed by the task's description, "<videoId>|<uuid>": a cancelled task's last callback can arrive
    // after a new task for the same video started, and must not complete (or fail) that one.
    private val pending = mutableMapOf<String, CompletableDeferred<Unit>>()

    // Attempts stopped by [cancel]: a "finished" callback still on its way must not record their package.
    private val cancelled = mutableSetOf<String>()

    // Videos removed in this run: a task left from an earlier run (so not in [pending]) that finishes after
    // the removal is dropped the same way. A new download for the video takes it off.
    private val removed = mutableSetOf<String>()

    private fun videoIdOf(description: String): String = description.substringBefore('|')
    private val delegate = Delegate()
    private val session: AVAssetDownloadURLSession by lazy {
        AVAssetDownloadURLSession.sessionWithConfiguration(
            NSURLSessionConfiguration.backgroundSessionConfigurationWithIdentifier(IDENTIFIER),
            delegate,
            NSOperationQueue.mainQueue,
        )
    }

    // Tasks an earlier launch started that ended with nobody waiting (video id, saved or not), kept until
    // [onOrphanDone] is set.
    private val doneOrphans = mutableListOf<Pair<String, Boolean>>()

    /** Told the video id of such a task and whether its package was saved. Main thread only. */
    var onOrphanDone: ((String, Boolean) -> Unit)? = null
        set(value) {
            field = value
            if (value != null) doneOrphans.toList().also { doneOrphans.clear() }.forEach { (id, saved) -> value(id, saved) }
        }

    /** The video ids of the tasks an earlier launch started that still run. */
    suspend fun orphanIds(): List<String> =
        suspendCancellableCoroutine<List<Any?>> { continuation ->
            session.getAllTasksWithCompletionHandler { continuation.resume(it.orEmpty()) }
        }.filterIsInstance<NSURLSessionTask>()
            .mapNotNull { it.taskDescription?.takeIf { description -> description !in pending }?.let(::videoIdOf) }
            .distinct()

    /** Reattaches to tasks an earlier launch started, so their results reach the delegate. Main thread only. */
    fun connect() {
        session
    }

    /** The downloaded movie package for [videoId], or null. */
    fun localUrl(videoId: String): NSURL? {
        val relative = NSUserDefaults.standardUserDefaults.stringForKey(KEY_PREFIX + videoId) ?: return null
        val path = NSHomeDirectory() + "/" + relative
        return if (NSFileManager.defaultManager.fileExistsAtPath(path)) NSURL.fileURLWithPath(path) else null
    }

    /**
     * Downloads the HLS stream at [hlsUrl]; completes when the package is saved. Main thread only.
     * [quality] is the "Video · Download" label: the smallest resolution at least that tall is saved.
     */
    fun start(
        videoId: String,
        title: String,
        hlsUrl: String,
        quality: String,
    ): CompletableDeferred<Unit> {
        val result = CompletableDeferred<Unit>()
        removed -= videoId
        val url = NSURL.URLWithString(hlsUrl)
        // A square of the label's height, so a portrait video is held to the same height as a landscape one.
        val options =
            quality.removeSuffix("p").toIntOrNull()?.let { height ->
                mapOf<Any?, Any?>(
                    AVAssetDownloadTaskMinimumRequiredPresentationSizeKey to NSValue.valueWithCGSize(CGSizeMake(height.toDouble(), height.toDouble())),
                )
            }
        val task = url?.let { session.assetDownloadTaskWithURLAsset(AVURLAsset(uRL = it, options = null), title, null, options) }
        if (task == null) {
            result.completeExceptionally(IllegalStateException("Cannot start the video download"))
            return result
        }
        val description = videoId + "|" + NSUUID().UUIDString
        pending[description] = result
        task.taskDescription = description
        task.resume()
        return result
    }

    /**
     * Stops the video downloads for [videoId] that exist now (Pause all, removal). The task list arrives
     * later, by which time a new task for the same video may have started: that one is spared.
     */
    fun cancel(videoId: String) {
        val doomed = pending.keys.filter { videoIdOf(it) == videoId }.toSet()
        cancelled += doomed
        session.getAllTasksWithCompletionHandler { tasks ->
            tasks
                .orEmpty()
                .filterIsInstance<NSURLSessionTask>()
                .filter { task ->
                    val description = task.taskDescription ?: return@filter false
                    videoIdOf(description) == videoId && (description in doomed || description !in pending)
                }.forEach { it.cancel() }
        }
    }

    /**
     * Cancels the video tasks an earlier launch started (none of this launch's attempts own them) and
     * returns their video ids: Pause all must reach a download iOS kept running while the app was gone.
     */
    suspend fun cancelOrphans(): List<String> {
        val tasks =
            suspendCancellableCoroutine<List<Any?>> { continuation ->
                session.getAllTasksWithCompletionHandler { continuation.resume(it.orEmpty()) }
            }
        val ids = mutableListOf<String>()
        tasks.filterIsInstance<NSURLSessionTask>().forEach { task ->
            val description = task.taskDescription ?: return@forEach
            if (description in pending) return@forEach
            // A "finished" callback already on its way must drop the package too.
            cancelled += description
            task.cancel()
            ids += videoIdOf(description)
        }
        return ids.distinct()
    }

    fun remove(videoId: String) {
        removed += videoId
        localUrl(videoId)?.let { NSFileManager.defaultManager.removeItemAtURL(it, null) }
        NSUserDefaults.standardUserDefaults.removeObjectForKey(KEY_PREFIX + videoId)
        cancel(videoId)
    }

    private class Delegate :
        NSObject(),
        AVAssetDownloadDelegateProtocol {
        @ObjCSignatureOverride
        override fun URLSession(
            session: NSURLSession,
            assetDownloadTask: AVAssetDownloadTask,
            didFinishDownloadingToURL: NSURL,
        ) {
            val description = assetDownloadTask.taskDescription ?: return
            val videoId = videoIdOf(description)
            // Paused or removed while it was finishing: the package goes, and is not recorded.
            if (description in cancelled || (videoId in removed && description !in pending)) {
                NSFileManager.defaultManager.removeItemAtURL(didFinishDownloadingToURL, null)
                return
            }
            val path = didFinishDownloadingToURL.path ?: return
            val relative = path.removePrefix(NSHomeDirectory()).removePrefix("/")
            NSUserDefaults.standardUserDefaults.setObject(relative, KEY_PREFIX + videoId)
        }

        @ObjCSignatureOverride
        override fun URLSession(
            session: NSURLSession,
            task: NSURLSessionTask,
            didCompleteWithError: NSError?,
        ) {
            val description = task.taskDescription ?: return
            val videoId = videoIdOf(description)
            cancelled -= description
            val waiting = pending.remove(description)
            if (waiting == null) {
                // From an earlier launch (one through the relay fails once the app is gone): no job is
                // left to record it. Cancelled (Pause all, removal) is neither saved nor failed.
                val saved = didCompleteWithError == null && localUrl(videoId) != null
                if (saved || (didCompleteWithError != null && didCompleteWithError.code != NSURLErrorCancelled)) {
                    onOrphanDone?.invoke(videoId, saved) ?: doneOrphans.add(videoId to saved)
                }
                return
            }
            if (didCompleteWithError == null && localUrl(videoId) != null) {
                waiting.complete(Unit)
            } else {
                Logger.w("IosVideoDownloads", "$videoId video download failed: ${didCompleteWithError?.localizedDescription}")
                waiting.completeExceptionally(IllegalStateException(didCompleteWithError?.localizedDescription ?: "Video download failed"))
            }
        }
    }
}
