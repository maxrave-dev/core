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

package com.maxrave.media3.ui

import android.app.PictureInPictureParams
import android.content.Context
import android.os.Build
import androidx.activity.ComponentActivity
import androidx.compose.animation.Crossfade
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.Tracks
import androidx.media3.common.VideoSize
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.okhttp.OkHttpDataSource
import com.maxrave.ktorext.network.applyAppNetwork
import okhttp3.OkHttpClient
import androidx.media3.datasource.FileDataSource
import androidx.media3.datasource.cache.CacheDataSink
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.datasource.cache.SimpleCache
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.ui.compose.PlayerSurface
import androidx.media3.ui.compose.SURFACE_TYPE_SURFACE_VIEW
import androidx.media3.ui.compose.modifiers.resizeWithContentScale
import androidx.media3.ui.compose.state.rememberPresentationState
import coil3.compose.AsyncImage
import coil3.request.CachePolicy
import coil3.request.ImageRequest
import coil3.request.crossfade
import com.maxrave.common.Config
import com.maxrave.domain.data.model.metadata.Lyrics
import com.maxrave.domain.data.model.streams.TimeLine
import com.maxrave.domain.data.model.ui.ScreenSizeInfo
import com.maxrave.domain.manager.DataStoreManager
import com.maxrave.logger.Logger
import com.maxrave.media3.ui.extension.KeepScreenOn
import org.koin.compose.koinInject
import org.koin.core.qualifier.named
import kotlin.math.roundToInt

/** One client for every canvas player; it reads the network settings per connection, so it follows changes. */
private val canvasHttpClient: OkHttpClient by lazy { OkHttpClient.Builder().applyAppNetwork().build() }

private val RICH_SYNC_TIMESTAMP_REGEX = Regex("""<\d{2}:\d{2}\.\d{2,3}>\s*""")

@androidx.annotation.OptIn(UnstableApi::class)
@Composable
fun MediaPlayerView(
    modifier: Modifier = Modifier,
    context: Context,
    density: Density,
    url: String,
    screenSize: ScreenSizeInfo,
    cropToBounds: Boolean = false,
    onFirstFrame: () -> Unit = {},
) {
    val canvasCache: SimpleCache = koinInject<SimpleCache>(named(Config.CANVAS_CACHE))

    var widthPx by rememberSaveable {
        mutableIntStateOf(screenSize.wPX)
    }

    var keepScreenOn by rememberSaveable {
        mutableStateOf(false)
    }

    val playerListener =
        remember {
            object : Player.Listener {
                override fun onVideoSizeChanged(videoSize: VideoSize) {
                    super.onVideoSizeChanged(videoSize)
                    Logger.w("MediaPlayerView", "Video size changed: ${videoSize.width} / ${videoSize.height}")
                    if (videoSize.width != 0 && videoSize.height != 0) {
                        val h = (videoSize.width.toFloat() / videoSize.height) * screenSize.hPX
                        Logger.w("MediaPlayerView", "Calculated width: $h")
                        widthPx = h.roundToInt()
                    }
                }

                override fun onIsPlayingChanged(isPlaying: Boolean) {
                    super.onIsPlayingChanged(isPlaying)
                    keepScreenOn = isPlaying
                }
            }
        }

    // Initialize ExoPlayer
    val exoPlayer =
        remember {
            val cacheSink =
                CacheDataSink
                    .Factory()
                    .setCache(canvasCache)
            // OkHttp with the app's network settings (proxy, Secure DNS, Downloaded music only), like
            // the song player; the stock HTTP stack would skip all three.
            val upstreamFactory = DefaultDataSource.Factory(context, OkHttpDataSource.Factory(canvasHttpClient))
            val downStreamFactory = FileDataSource.Factory()
            val cacheDataSourceFactory =
                CacheDataSource
                    .Factory()
                    .setCache(canvasCache)
                    .setCacheWriteDataSinkFactory(cacheSink)
                    .setCacheReadDataSourceFactory(downStreamFactory)
                    .setUpstreamDataSourceFactory(upstreamFactory)
                    .setFlags(CacheDataSource.FLAG_IGNORE_CACHE_ON_ERROR)
            ExoPlayer
                .Builder(context)
                .setLoadControl(
                    DefaultLoadControl
                        .Builder()
                        .setPrioritizeTimeOverSizeThresholds(false)
                        .build(),
                ).setMediaSourceFactory(
                    DefaultMediaSourceFactory(cacheDataSourceFactory),
                ).build()
                .apply {
                    addListener(playerListener)
                    videoScalingMode = C.VIDEO_SCALING_MODE_DEFAULT
                }
        }

    // Create a MediaSource
    val mediaSource =
        remember(url) {
            MediaItem.fromUri(url)
        }

    // Set MediaSource to ExoPlayer
    LaunchedEffect(mediaSource) {
        exoPlayer.setMediaItem(mediaSource)
        exoPlayer.prepare()
        exoPlayer.play()
        exoPlayer.repeatMode = Player.REPEAT_MODE_ONE
    }

    // Manage lifecycle events
    DisposableEffect(Unit) {
        onDispose {
            exoPlayer.removeListener(playerListener)
            exoPlayer.release()
        }
    }

    if (keepScreenOn) {
        KeepScreenOn()
    }

    val presentationState = rememberPresentationState(exoPlayer)
    // Media3 lifts coverSurface on EVENT_RENDERED_FIRST_FRAME: the moment the shutter below goes.
    val currentOnFirstFrame by rememberUpdatedState(onFirstFrame)
    LaunchedEffect(presentationState.coverSurface) {
        if (!presentationState.coverSurface) currentOnFirstFrame()
    }
    if (cropToBounds) {
        // Center scale-to-cover (ContentScale.Crop) into whatever frame the caller gives us.
        // resizeWithContentScale keeps the true video aspect ratio (no stretch), scales it
        // to fully cover the frame using the real videoSizeDp, then clips the overflow.
        Box(modifier = modifier.graphicsLayer { clip = true }) {
            PlayerSurface(
                player = exoPlayer,
                surfaceType = SURFACE_TYPE_SURFACE_VIEW,
                modifier =
                    Modifier
                        .fillMaxSize()
                        .resizeWithContentScale(
                            contentScale = ContentScale.Crop,
                            sourceSizeDp = presentationState.videoSizeDp,
                        ),
            )

            if (presentationState.coverSurface) {
                // Cover the surface that is being prepared with a shutter
                Box(Modifier.matchParentSize().background(Color.Black))
            }
        }
    } else {
        Box(modifier = modifier.graphicsLayer { clip = true }) {
            PlayerSurface(
                player = exoPlayer,
                surfaceType = SURFACE_TYPE_SURFACE_VIEW,
                modifier =
                    Modifier
                        .fillMaxHeight()
                        .width(with(density) { widthPx.toDp() })
                        .align(Alignment.Center),
            )

            if (presentationState.coverSurface) {
                // Cover the surface that is being prepared with a shutter
                Box(Modifier.background(Color.Black))
            }
        }
    }
}

/**
 * Aspect ratio (width / height) of the video [playerName] is showing, or null while it has no
 * video size. From [rememberPresentationState], which reads the player's current size before it
 * listens, so a frame composed mid-video gets the right shape at once — the same reason the
 * surface below takes its own ratio from there.
 */
@androidx.annotation.OptIn(UnstableApi::class)
@Composable
fun rememberVideoAspectRatio(playerName: String): Float? {
    val player: Player = koinInject(named(playerName))
    val size = rememberPresentationState(player).videoSizeDp ?: return null
    return size.width / size.height
}

@Composable
@androidx.annotation.OptIn(UnstableApi::class)
fun MediaPlayerViewWithSubtitle(
    modifier: Modifier = Modifier,
    context: Context,
    activity: ComponentActivity,
    playerName: String,
    shouldPip: Boolean = false,
    shouldShowSubtitle: Boolean,
    shouldScaleDownSubtitle: Boolean = false,
    isInPipMode: Boolean,
    timelineState: TimeLine,
    lyricsData: Lyrics? = null,
    translatedLyricsData: Lyrics? = null,
    mainTextStyle: TextStyle,
    translatedTextStyle: TextStyle,
) {
    val player: Player = koinInject(named(playerName))

    // Subtitles over the video are lyrics like any other, so they take the same audio-delay
    // correction the lyrics sheet does. timelineState is used for nothing else in this composable,
    // but it is subtracted at each read rather than up front so the parameter keeps meaning "where
    // the player is".
    val lyricsOffsetMs by koinInject<DataStoreManager>().lyricsOffsetMs.collectAsState(0)

    var shouldEnterPipMode by rememberSaveable {
        mutableStateOf(false)
    }

    var showArtwork by rememberSaveable {
        mutableStateOf(false)
    }

    var artworkUri by rememberSaveable {
        mutableStateOf<String?>(null)
    }

    var currentLineIndex by rememberSaveable {
        mutableIntStateOf(-1)
    }
    var currentTranslatedLineIndex by rememberSaveable {
        mutableIntStateOf(-1)
    }

    LaunchedEffect(key1 = timelineState, key2 = lyricsOffsetMs) {
        val lines = lyricsData?.lines ?: return@LaunchedEffect
        val translatedLines = translatedLyricsData?.lines
        // What the ear is hearing right now, rather than where the player is.
        val nowMs = timelineState.current - lyricsOffsetMs
        if (nowMs > 0L) {
            lines.indices.forEach { i ->
                val sentence = lines[i]
                val startTimeMs = sentence.startTimeMs.toLong()

                // estimate the end time of the current sentence based on the start time of the next sentence
                val endTimeMs =
                    if (i < lines.size - 1) {
                        lines[i + 1].startTimeMs.toLong()
                    } else {
                        // if this is the last sentence, set the end time to be some default value (e.g., 1 minute after the start time)
                        startTimeMs + 60000
                    }
                if (nowMs in startTimeMs..endTimeMs) {
                    currentLineIndex = i
                }
            }
            translatedLines?.indices?.forEach { i ->
                val sentence = translatedLines[i]
                val startTimeMs = sentence.startTimeMs.toLong()

                // estimate the end time of the current sentence based on the start time of the next sentence
                val endTimeMs =
                    if (i < translatedLines.size - 1) {
                        translatedLines[i + 1].startTimeMs.toLong()
                    } else {
                        // if this is the last sentence, set the end time to be some default value (e.g., 1 minute after the start time)
                        startTimeMs + 60000
                    }
                if (nowMs in startTimeMs..endTimeMs) {
                    currentTranslatedLineIndex = i
                }
            }
            if (lines.isNotEmpty() &&
                (
                    nowMs in (
                        0..(
                            lines.getOrNull(0)?.startTimeMs
                                ?: "0"
                        ).toLong()
                    )
                )
            ) {
                currentLineIndex = -1
                currentTranslatedLineIndex = -1
            }
        } else {
            currentLineIndex = -1
            currentTranslatedLineIndex = -1
        }
    }

    val playerListener =
        remember {
            object : Player.Listener {
                override fun onMediaItemTransition(
                    mediaItem: MediaItem?,
                    reason: Int,
                ) {
                    super.onMediaItemTransition(mediaItem, reason)
                    artworkUri = mediaItem?.mediaMetadata?.artworkUri?.toString()
                }

                override fun onTracksChanged(tracks: Tracks) {
                    super.onTracksChanged(tracks)
                    if (!tracks.groups.isEmpty()) {
                        for (arrayIndex in 0 until tracks.groups.size) {
                            var done = false
                            for (groupIndex in 0 until tracks.groups[arrayIndex].length) {
                                val sampleMimeType = tracks.groups[arrayIndex].getTrackFormat(groupIndex).sampleMimeType
                                if (sampleMimeType != null && sampleMimeType.contains("video")) {
                                    showArtwork = false
                                    done = true
                                    break
                                } else {
                                    showArtwork = true
                                }
                            }
                            if (done) {
                                break
                            }
                        }
                    }
                }

                override fun onIsPlayingChanged(isPlaying: Boolean) {
                    super.onIsPlayingChanged(isPlaying)
                    shouldEnterPipMode = isPlaying && shouldPip
                }
            }
        }

    DisposableEffect(Unit) {
        shouldEnterPipMode = shouldPip
        onDispose {
            shouldEnterPipMode = false
            player.removeListener(playerListener)
            Logger.w("MediaPlayerView", "Disposing ExoPlayer")
            if (shouldPip && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                val builder = PictureInPictureParams.Builder()

                // Add autoEnterEnabled for versions S and up
                builder.setAutoEnterEnabled(false)
                activity.setPictureInPictureParams(builder.build())
            }
        }
    }
    LaunchedEffect(player) {
        // Same reason as the aspect ratio below: a view composed mid-song (Now Playing reopened,
        // fullscreen) hears no track or item change, so start from what the player already has.
        playerListener.onTracksChanged(player.currentTracks)
        artworkUri = player.currentMediaItem?.mediaMetadata?.artworkUri?.toString()
        player.addListener(playerListener)
        (player as? ExoPlayer)?.videoScalingMode = C.VIDEO_SCALING_MODE_DEFAULT
    }

    val presentationState = rememberPresentationState(player)

    LaunchedEffect(shouldEnterPipMode) {
        Logger.w("MediaPlayerView", "shouldEnterPipMode: $shouldEnterPipMode")
    }

    if (shouldPip && Build.VERSION.SDK_INT < Build.VERSION_CODES.S) {
        val currentShouldEnterPipMode by rememberUpdatedState(newValue = shouldEnterPipMode)
        DisposableEffect(context) {
            val onUserLeaveBehavior =
                Runnable {
                    if (currentShouldEnterPipMode) {
                        activity.enterPictureInPictureMode(PictureInPictureParams.Builder().build())
                    }
                }
            activity.addOnUserLeaveHintListener(
                onUserLeaveBehavior,
            )
            onDispose {
                activity.removeOnUserLeaveHintListener(
                    onUserLeaveBehavior,
                )
            }
        }
    }

    Box(
        modifier =
            modifier
                .then(
                    if (shouldPip && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                        Modifier.onGloballyPositioned { layoutCoordinates ->
                            val builder = PictureInPictureParams.Builder()

                            // Add autoEnterEnabled for versions S and up
                            builder.setAutoEnterEnabled(shouldEnterPipMode)
                            activity?.setPictureInPictureParams(builder.build())
                        }
                    } else {
                        Modifier
                    },
                ),
        contentAlignment = Alignment.Center,
    ) {
        KeepScreenOn()
        Crossfade(showArtwork) {
            if (it) {
                AsyncImage(
                    model =
                        ImageRequest
                            .Builder(LocalContext.current)
                            .data(
                                artworkUri,
                            ).diskCachePolicy(CachePolicy.ENABLED)
                            .diskCacheKey(
                                artworkUri,
                            ).crossfade(550)
                            .build(),
                    contentDescription = null,
                    contentScale = ContentScale.FillHeight,
                    modifier =
                        Modifier
                            .fillMaxHeight()
                            .align(Alignment.Center),
                )
            } else {
                PlayerSurface(
                    player = player,
                    surfaceType = SURFACE_TYPE_SURFACE_VIEW,
                    modifier =
                        Modifier
                            .wrapContentSize()
                            // The size the player already has, not a listener waiting for a change:
                            // the Full build's session player is a CastPlayer, which only reports a
                            // size that differs from its last one, so a view composed mid-video
                            // (Now Playing reopened after fullscreen) never heard it and sat at 16:9.
                            .aspectRatio(presentationState.videoSizeDp?.let { it.width / it.height } ?: 16f / 9)
                            .align(Alignment.Center),
                )

                if (presentationState.coverSurface) {
                    // Cover the surface that is being prepared with a shutter
                    Box(Modifier.background(Color.Black))
                }
            }
        }
        if (lyricsData != null && shouldShowSubtitle) {
            Crossfade(
                currentLineIndex != -1,
                modifier =
                    Modifier
                        .align(Alignment.BottomCenter)
                        .fillMaxSize(),
            ) {
                val lines = lyricsData.lines ?: return@Crossfade
                if (it) {
                    Box(
                        Modifier
                            .fillMaxWidth()
                            .fillMaxHeight()
                            .padding(bottom = if (isInPipMode || shouldScaleDownSubtitle) 10.dp else 40.dp)
                            .align(Alignment.BottomCenter),
                        contentAlignment = Alignment.BottomCenter,
                    ) {
                        Box(Modifier.fillMaxWidth(0.7f)) {
                            Column(
                                Modifier.align(Alignment.BottomCenter),
                                horizontalAlignment = Alignment.CenterHorizontally,
                            ) {
                                Text(
                                    text =
                                        lines
                                            .getOrNull(currentLineIndex)
                                            ?.words
                                            ?.replace(RICH_SYNC_TIMESTAMP_REGEX, "")
                                            ?.trim()
                                            ?: return@Crossfade,
                                    style =
                                        mainTextStyle
                                            .let {
                                                if (isInPipMode || shouldScaleDownSubtitle) {
                                                    it.copy(fontSize = it.fontSize * 0.8f)
                                                } else {
                                                    it
                                                }
                                            },
                                    color = Color.White,
                                    textAlign = TextAlign.Center,
                                    modifier =
                                        Modifier
                                            .padding(4.dp)
                                            .background(Color.Black.copy(alpha = 0.5f))
                                            .wrapContentWidth(),
                                )
                                Crossfade(translatedLyricsData?.lines != null, label = "") { translate ->
                                    val translateLines = translatedLyricsData?.lines ?: return@Crossfade
                                    if (translate) {
                                        Text(
                                            text =
                                                translateLines
                                                    .getOrNull(
                                                        currentTranslatedLineIndex,
                                                    )?.words
                                                    ?.replace(RICH_SYNC_TIMESTAMP_REGEX, "")
                                                    ?.trim()
                                                    ?: return@Crossfade,
                                            style =
                                                translatedTextStyle.let {
                                                    if (isInPipMode || shouldScaleDownSubtitle) {
                                                        it.copy(fontSize = it.fontSize * 0.8f)
                                                    } else {
                                                        it
                                                    }
                                                },
                                            color = Color.Yellow,
                                            textAlign = TextAlign.Center,
                                            modifier =
                                                Modifier
                                                    .background(Color.Black.copy(alpha = 0.5f))
                                                    .wrapContentWidth(),
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}