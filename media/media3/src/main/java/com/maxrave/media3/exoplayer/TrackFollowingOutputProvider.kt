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
