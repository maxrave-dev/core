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

package com.maxrave.media3.utils

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.util.TypedValue
import androidx.media3.common.util.BitmapLoader
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.SizeLimitedBitmapLoader
import coil3.imageLoader
import coil3.request.ErrorResult
import coil3.request.ImageRequest
import coil3.request.allowHardware
import coil3.toBitmap
import com.google.common.util.concurrent.ListenableFuture
import com.maxrave.logger.Logger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.guava.future
import java.util.concurrent.ExecutionException
import kotlin.math.min
import kotlin.math.roundToInt

@UnstableApi
class CoilBitmapLoader(
    private val context: Context,
    private val coroutineScope: CoroutineScope,
) : BitmapLoader {
    override fun supportsMimeType(mimeType: String): Boolean = true

    override fun decodeBitmap(data: ByteArray): ListenableFuture<Bitmap> =
        coroutineScope.future(Dispatchers.IO) {
            BitmapFactory.decodeByteArray(data, 0, data.size)
                ?: error("Could not decode image data")
        }

    override fun loadBitmap(uri: Uri): ListenableFuture<Bitmap> =
        coroutineScope.future(Dispatchers.IO) {
            val result =
                (
                    context.imageLoader.execute(
                        ImageRequest
                            .Builder(context)
                            .data(uri)
                            .allowHardware(false)
                            .build(),
                    )
                )
            if (result is ErrorResult) {
                throw ExecutionException(result.throwable)
            }
            try {
                result.image?.toBitmap() ?: throw ExecutionException(NullPointerException())
            } catch (e: Exception) {
                throw ExecutionException(e)
            }
        }
}

/**
 * The dp the platform sizes metadata artwork by: `config_mediaMetadataBitmapMaxSize`, 320dp in
 * AOSP's `core/res/res/values/config.xml`.
 */
private const val ARTWORK_LIMIT_DP = 320f

/**
 * [loader] capped at the artwork size the platform's own `MediaSession` will accept.
 *
 * The framework resolves that limit against the APP's resources (AOSP `MediaSession.java`:
 * `mMaxBitmapSize = context.getResources().getDimensionPixelSize(config_mediaMetadataBitmapMaxSize)`,
 * identical on android14/15/16), while Media3 resolves the same dp against `Resources.getSystem()`.
 * On a ROM that gives the app a density of its own the two differ, `setMetadata` then rescales the
 * shared bitmap itself, and some ROMs recycle the source in that path — the next metadata update
 * dies with "cannot use a recycled source in createBitmap" (#2500, and #1248 / #1276 before it).
 *
 * Capping here with the framework's own number means the framework never has to touch the bitmap.
 * The number comes from the ROM itself ([platformArtworkLimitPx]) rather than from a hardcoded dp,
 * so a ROM carrying a different value is covered too.
 *
 * Any failure returns [loader] untouched, i.e. exactly today's behaviour.
 */
@UnstableApi
fun sizeLimitedForSession(
    context: Context,
    loader: BitmapLoader,
): BitmapLoader =
    try {
        // A ROM that brings an artwork limit of its own gets the smaller of the two, see romArtworkLimitPx (#2560).
        val limit = min(platformArtworkLimitPx(context), romArtworkLimitPx(context))
        // Media3 wraps this again with makeShared = true, so sharing here would copy the pixels twice.
        if (limit > 0) SizeLimitedBitmapLoader(loader, limit, /* makeShared = */ false) else loader
    } catch (e: Throwable) {
        Logger.w("CoilBitmapLoader", "Artwork size cap unavailable, using the plain loader: ${e.message}")
        loader
    }

/**
 * The value the ROM itself carries for `config_mediaMetadataBitmapMaxSize`, resolved against the
 * APP's resources — the same number `MediaSession.setMetadata` compares artwork against.
 *
 * It is an internal platform resource with no public constant, so a name lookup is the only way to
 * read it; media3-session's own `MediaSessionImpl.getMediaMetadataBitmapMaxSize()` does exactly
 * this, under the same lint suppression. A ROM that renamed or dropped it falls back to AOSP's own
 * [ARTWORK_LIMIT_DP].
 */
@SuppressLint("DiscouragedApi")
private fun platformArtworkLimitPx(context: Context): Int {
    val resources = context.resources
    val id = resources.getIdentifier("config_mediaMetadataBitmapMaxSize", "dimen", "android")
    if (id != 0) {
        val fromRom = resources.getDimensionPixelSize(id)
        if (fromRom > 0) return fromRom
    }
    return TypedValue
        .applyDimension(
            TypedValue.COMPLEX_UNIT_DIP,
            ARTWORK_LIMIT_DP,
            resources.displayMetrics,
        ).roundToInt()
}

/**
 * The artwork limit of a ROM that carries the "Limit Max album artwork bitmap size" framework patch,
 * or [Int.MAX_VALUE] on every other ROM.
 *
 * That patch makes `MediaSession.setMetadata` compare artwork against an integer of its own,
 * `config_maxBitmapSizePx` (480 px by default, 500 or 640 in some overlays), instead of
 * `config_mediaMetadataBitmapMaxSize`. Its `MediaMetadata.Builder.scaleBitmap` then recycles the
 * bitmap it was given after rescaling it. Media3 caches that bitmap and hands the same instance to the
 * next `setMetadata`, which dies with "cannot use a recycled source in createBitmap" (#2560). A 544 px
 * song cover sits between the two limits, so [platformArtworkLimitPx] alone never caught it.
 */
@SuppressLint("DiscouragedApi")
private fun romArtworkLimitPx(context: Context): Int {
    val resources = context.resources
    val id = resources.getIdentifier("config_maxBitmapSizePx", "integer", "android")
    if (id != 0) {
        val fromRom = resources.getInteger(id)
        if (fromRom > 0) return fromRom
    }
    return Int.MAX_VALUE
}