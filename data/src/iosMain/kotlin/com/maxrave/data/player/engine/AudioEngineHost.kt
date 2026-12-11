@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package com.maxrave.data.player.engine

import com.maxrave.logger.Logger
import platform.AVFAudio.AVAudioEngine
import platform.AVFAudio.AVAudioEngineConfigurationChangeNotification
import platform.AVFAudio.AVAudioFormat
import platform.AVFAudio.AVAudioSession
import platform.AVFAudio.AVAudioSourceNode
import platform.AVFAudio.AVAudioUnitTimePitch
import platform.AVFAudio.IOBufferDuration
import platform.AVFAudio.outputLatency
import platform.Foundation.NSNotificationCenter
import platform.Foundation.NSOperationQueue
import platform.darwin.NSObjectProtocol

/**
 * The AVAudioEngine both decks play through: each deck's source node into its own time-pitch unit, both
 * into the main mixer. One output for both, so a crossfade reaches AirPlay as one stream (two AVPlayers
 * could not share an AirPlay 2 route). Main thread only.
 */
internal class AudioEngineHost(
    private val decks: List<EngineDeck>,
) {
    private val format = AVAudioFormat(standardFormatWithSampleRate = ENGINE_SAMPLE_RATE.toDouble(), channels = 2u)
    private var engine: AVAudioEngine? = null
    private var observer: NSObjectProtocol? = null

    var running = false
        private set

    /** iOS stopped the engine to change its output (a new route or sample rate); runs on the main queue. */
    var onConfigurationChange: (() -> Unit)? = null

    var volume = 1f
        set(value) {
            field = value
            engine?.mainMixerNode?.outputVolume = value
        }

    /** How long a frame takes from the decks to the ear: the output's own latency and its I/O buffer. */
    var outputLatencySeconds = 0.0
        private set

    fun refreshLatency() {
        val session = AVAudioSession.sharedInstance()
        outputLatencySeconds = session.outputLatency + session.IOBufferDuration
    }

    fun start(): Boolean {
        if (running) return true
        val current = engine ?: build().also { engine = it }
        current.prepare()
        running = current.startAndReturnError(null)
        if (!running) Logger.w(TAG, "The audio engine did not start")
        refreshLatency()
        return running
    }

    fun pause() {
        if (running) engine?.pause()
        running = false
    }

    /** Drops the graph (its nodes are gone after a media services reset); the next [start] builds it anew. */
    fun rebuild() {
        engine?.stop()
        observer?.let { NSNotificationCenter.defaultCenter.removeObserver(it) }
        observer = null
        engine = null
        running = false
    }

    private fun build(): AVAudioEngine {
        val built = AVAudioEngine()
        decks.forEach { deck ->
            val source =
                // Named: Kotlin 2.5's iOS platform libraries also expose initWithFormat:realtimeSafeRenderBlock:
                // with the same block type, so a trailing lambda no longer resolves.
                AVAudioSourceNode(
                    format = format,
                    renderBlock = { isSilence, _, frameCount, data ->
                        deck.render(isSilence, frameCount.toInt(), data)
                    },
                )
            val timePitch = AVAudioUnitTimePitch()
            built.attachNode(source)
            built.attachNode(timePitch)
            built.connect(source, to = timePitch, format = format)
            built.connect(timePitch, to = built.mainMixerNode, format = format)
            deck.attach(timePitch)
        }
        built.mainMixerNode.outputVolume = volume
        observer =
            NSNotificationCenter.defaultCenter.addObserverForName(AVAudioEngineConfigurationChangeNotification, built, NSOperationQueue.mainQueue) { _ ->
                running = false
                onConfigurationChange?.invoke()
            }
        return built
    }

    private companion object {
        const val TAG = "AudioEngineHost"
    }
}
