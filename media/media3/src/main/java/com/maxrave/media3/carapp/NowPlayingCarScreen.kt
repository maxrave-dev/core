package com.maxrave.media3.carapp

import android.os.Bundle
import androidx.car.app.CarContext
import androidx.car.app.CarToast
import androidx.car.app.Screen
import androidx.car.app.media.model.MediaPlaybackTemplate
import androidx.car.app.model.Action
import androidx.car.app.model.CarIcon
import androidx.car.app.model.Header
import androidx.car.app.model.Template
import androidx.core.graphics.drawable.IconCompat
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.MediaBrowser
import androidx.media3.session.SessionCommand
import com.google.common.util.concurrent.ListenableFuture
import com.maxrave.common.MEDIA_CUSTOM_COMMAND
import com.maxrave.logger.Logger
import com.maxrave.domain.mediaservice.handler.MediaPlayerHandler
import com.maxrave.media3.R
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.guava.await
import kotlinx.coroutines.launch
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject

/**
 * Now-playing screen for Android Auto. The host renders artwork, seek bar and
 * transport controls from the MediaSession token registered by
 * [SimpMusicCarSession]; the app only owns the header — queue name as title
 * plus a queue button, which the classic media surface never allowed us to
 * customize. Quick add puts the playing song in the playlist picked in the app's
 * Android Auto settings.
 */
@UnstableApi
internal class NowPlayingCarScreen(
    carContext: CarContext,
    private val browserProvider: () -> ListenableFuture<MediaBrowser>,
) : Screen(carContext),
    KoinComponent {
    private val handler: MediaPlayerHandler by inject()
    private val screenScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    init {
        lifecycle.addObserver(
            object : DefaultLifecycleObserver {
                override fun onDestroy(owner: LifecycleOwner) {
                    screenScope.cancel()
                }
            },
        )
        screenScope.launch {
            handler.queueData.collect { invalidate() }
        }
    }

    override fun onGetTemplate(): Template {
        val queueTitle =
            handler.queueData.value
                ?.data
                ?.playlistName
                ?.takeIf { it.isNotBlank() }
        return MediaPlaybackTemplate
            .Builder()
            .setHeader(
                Header
                    .Builder()
                    .setTitle(queueTitle ?: "Queue")
                    .addEndHeaderAction(
                        Action
                            .Builder()
                            .setIcon(
                                CarIcon
                                    .Builder(
                                        IconCompat.createWithResource(carContext, R.drawable.baseline_playlist_add_24),
                                    ).build(),
                            ).setOnClickListener { quickAdd() }
                            .build(),
                    ).addEndHeaderAction(
                        Action
                            .Builder()
                            .setIcon(
                                CarIcon
                                    .Builder(
                                        IconCompat.createWithResource(carContext, R.drawable.ic_car_queue_music),
                                    ).build(),
                            ).setOnClickListener {
                                screenManager.push(QueueCarScreen(carContext))
                            }.build(),
                    ).build(),
            ).build()
    }

    private fun quickAdd() {
        screenScope.launch {
            val message =
                runCatching {
                    browserProvider()
                        .await()
                        .sendCustomCommand(SessionCommand(MEDIA_CUSTOM_COMMAND.QUICK_ADD, Bundle()), Bundle())
                        .await()
                        .extras
                        .getString(MEDIA_CUSTOM_COMMAND.KEY_MESSAGE)
                }.onFailure { Logger.e(TAG, "Quick add failed: ${it.message}") }
                    .getOrNull()
            CarToast.makeText(carContext, message ?: carContext.getString(R.string.quick_add_failed), CarToast.LENGTH_SHORT).show()
        }
    }

    private companion object {
        private const val TAG = "NowPlayingCarScreen"
    }
}
