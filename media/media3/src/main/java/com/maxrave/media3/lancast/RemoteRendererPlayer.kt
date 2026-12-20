package com.maxrave.media3.lancast

import android.os.Looper
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.SimpleBasePlayer
import androidx.media3.common.util.UnstableApi
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import com.maxrave.domain.mediaservice.player.RemoteRenderer
import com.maxrave.domain.mediaservice.player.RemoteStatus
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/**
 * What the MediaSession sees while the queue plays on a LAN receiver: the receiver's own state, one
 * item at a time. Swapped in as the forwarding player's delegate, so the notification, lock screen and
 * Android Auto stay in step and the service keeps its foreground. It reports a LOCAL device, so Google
 * Cast's CastPlayer never mistakes it for a Cast session. Transport commands go to the renderer.
 */
@UnstableApi
internal class RemoteRendererPlayer(
    private val renderer: RemoteRenderer,
    private val scope: CoroutineScope,
    private val onSeek: (Long) -> Unit,
) : SimpleBasePlayer(Looper.getMainLooper()) {
    private var item: MediaItem = MediaItem.EMPTY
    private var status = RemoteStatus()
    private var playWhenReady = false
    var ended = false
    var onPlayAfterEnd: (() -> Unit)? = null

    fun setItem(mediaItem: MediaItem) {
        item = mediaItem
        invalidateState()
    }

    fun update(newStatus: RemoteStatus) {
        status = newStatus
        if (!newStatus.buffering) playWhenReady = newStatus.playing
        invalidateState()
    }

    override fun getState(): State {
        val duration = if (status.durationMs > 0) status.durationMs * 1000 else C.TIME_UNSET
        return State
            .Builder()
            .setAvailableCommands(
                Player.Commands
                    .Builder()
                    .addAll(
                        Player.COMMAND_PLAY_PAUSE,
                        Player.COMMAND_SEEK_IN_CURRENT_MEDIA_ITEM,
                        Player.COMMAND_GET_CURRENT_MEDIA_ITEM,
                        Player.COMMAND_GET_METADATA,
                        Player.COMMAND_GET_TIMELINE,
                        Player.COMMAND_STOP,
                    ).build(),
            ).setPlayWhenReady(playWhenReady, Player.PLAY_WHEN_READY_CHANGE_REASON_REMOTE)
            .setPlaybackState(if (status.buffering) Player.STATE_BUFFERING else Player.STATE_READY)
            .setPlaylist(
                listOf(
                    MediaItemData
                        .Builder(item.mediaId.ifEmpty { "lan" })
                        .setMediaItem(item)
                        .setDurationUs(duration)
                        .build(),
                ),
            ).setCurrentMediaItemIndex(0)
            .setContentPositionMs(
                if (status.playing) {
                    PositionSupplier.getExtrapolating(status.positionMs, 1f)
                } else {
                    PositionSupplier.getConstant(status.positionMs)
                },
            ).build()
    }

    override fun handleSetPlayWhenReady(playWhenReady: Boolean): ListenableFuture<*> {
        this.playWhenReady = playWhenReady
        if (playWhenReady && ended) {
            ended = false
            onPlayAfterEnd?.invoke()
        } else {
            scope.launch { runCatching { if (playWhenReady) renderer.play() else renderer.pause() } }
        }
        return Futures.immediateVoidFuture()
    }

    override fun handleSeek(
        mediaItemIndex: Int,
        positionMs: Long,
        seekCommand: Int,
    ): ListenableFuture<*> {
        status = status.copy(positionMs = positionMs)
        scope.launch {
            onSeek(positionMs)
            runCatching { renderer.seek(positionMs) }
        }
        return Futures.immediateVoidFuture()
    }

    // Stop leaves the session on the receiver, paused, so nothing starts playing on this device.
    override fun handleStop(): ListenableFuture<*> = handleSetPlayWhenReady(false)
}
