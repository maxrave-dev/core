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

package com.maxrave.media3.exoplayer

import android.content.Context
import android.media.AudioTrack
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.audio.AudioOutput
import androidx.media3.exoplayer.audio.AudioOutputProvider
import androidx.media3.exoplayer.audio.AudioTrackAudioOutput
import androidx.media3.exoplayer.audio.AudioTrackAudioOutputProvider
import androidx.media3.exoplayer.audio.ForwardingAudioOutputProvider

/**
 * The output provider DefaultAudioSink would build for itself, handing every AudioTrack it makes to [onTrack].
 *
 * Not `setAudioTrackProvider`: with one set, Media3 picks the channel layout from the channel COUNT and drops
 * the mask the decoder reported (1.11.1 AudioTrackAudioOutputProvider.java:478). A wrapped provider costs the
 * sink one thing, its audio capabilities, which Media3 reads to decode IAMF only, a format never played here.
 */
@OptIn(UnstableApi::class)
internal class TrackFollowingOutputProvider(
    context: Context,
    private val onTrack: (AudioTrack) -> Unit,
) : ForwardingAudioOutputProvider(AudioTrackAudioOutputProvider.Builder(context).build()) {
    override fun getAudioOutput(config: AudioOutputProvider.OutputConfig): AudioOutput =
        super.getAudioOutput(config).also { output ->
            if (output is AudioTrackAudioOutput) onTrack(output.audioTrack)
        }
}
