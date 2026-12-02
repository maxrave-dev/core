@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class, kotlinx.cinterop.BetaInteropApi::class)

package com.maxrave.data.player

import com.maxrave.logger.Logger
import kotlinx.cinterop.ObjCSignatureOverride
import kotlinx.coroutines.CompletableDeferred
import platform.AVFoundation.AVAssetDownloadDelegateProtocol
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
import platform.Foundation.NSURLSessionTask
import platform.Foundation.NSUserDefaults
import platform.darwin.NSObject

/**
 * Offline video, Android's second download for a video track while "play video instead of audio" is on.
 * iOS plays YouTube video as HLS, and HLS is downloaded with AVAssetDownloadURLSession into a movie
 * package iOS manages; its location is kept relative to the home folder, which moves between installs.
 */
internal object IosVideoDownloads {
    private const val IDENTIFIER = "com.maxrave.simpmusic.video-downloads"
    private const val KEY_PREFIX = "videoDownload."

    private val pending = mutableMapOf<String, CompletableDeferred<Unit>>()
    private val delegate = Delegate()
    private val session: AVAssetDownloadURLSession by lazy {
        AVAssetDownloadURLSession.sessionWithConfiguration(
            NSURLSessionConfiguration.backgroundSessionConfigurationWithIdentifier(IDENTIFIER),
            delegate,
            NSOperationQueue.mainQueue,
        )
    }

    /** The downloaded movie package for [videoId], or null. */
    fun localUrl(videoId: String): NSURL? {
        val relative = NSUserDefaults.standardUserDefaults.stringForKey(KEY_PREFIX + videoId) ?: return null
        val path = NSHomeDirectory() + "/" + relative
        return if (NSFileManager.defaultManager.fileExistsAtPath(path)) NSURL.fileURLWithPath(path) else null
    }

    /** Downloads the HLS stream at [hlsUrl]; completes when the package is saved. Main thread only. */
    fun start(
        videoId: String,
        title: String,
        hlsUrl: String,
    ): CompletableDeferred<Unit> {
        val result = CompletableDeferred<Unit>()
        val url = NSURL.URLWithString(hlsUrl)
        val task = url?.let { session.assetDownloadTaskWithURLAsset(AVURLAsset(uRL = it, options = null), title, null, null) }
        if (task == null) {
            result.completeExceptionally(IllegalStateException("Cannot start the video download"))
            return result
        }
        pending[videoId] = result
        task.taskDescription = videoId
        task.resume()
        return result
    }

    fun remove(videoId: String) {
        localUrl(videoId)?.let { NSFileManager.defaultManager.removeItemAtURL(it, null) }
        NSUserDefaults.standardUserDefaults.removeObjectForKey(KEY_PREFIX + videoId)
        session.getAllTasksWithCompletionHandler { tasks ->
            tasks.orEmpty().filterIsInstance<NSURLSessionTask>().filter { it.taskDescription == videoId }.forEach { it.cancel() }
        }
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
            val videoId = assetDownloadTask.taskDescription ?: return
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
            val videoId = task.taskDescription ?: return
            val waiting = pending.remove(videoId) ?: return
            if (didCompleteWithError == null && localUrl(videoId) != null) {
                waiting.complete(Unit)
            } else {
                Logger.w("IosVideoDownloads", "$videoId video download failed: ${didCompleteWithError?.localizedDescription}")
                waiting.completeExceptionally(IllegalStateException(didCompleteWithError?.localizedDescription ?: "Video download failed"))
            }
        }
    }
}
