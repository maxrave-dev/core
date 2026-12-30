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

package com.maxrave.data.player

import com.maxrave.domain.data.player.LiveStreamRegistry
import com.maxrave.domain.mediaservice.automix.TrackStructure
import com.maxrave.domain.mediaservice.automix.TransitionPlan
import com.maxrave.domain.mediaservice.automix.TransitionPlanner
import com.maxrave.domain.repository.StreamRepository
import com.maxrave.logger.Logger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.time.TimeSource

/**
 * AutoMix and DJ crossfade math for iOS, copied from MpvPlayerAdapter so the two backends pick the
 * same fade length, tempo match and key shift. [measure] reads a track's structure (TrackStructureAnalyzer
 * over the 8 kHz decode); everything else is MpvPlayerAdapter's code, moved out of its class.
 */
internal class IosAutoMix(
    private val streamRepository: StreamRepository,
    private val coroutineScope: CoroutineScope,
    private val measure: suspend (String) -> TrackStructure?,
) {
    private val clock = TimeSource.Monotonic.markNow()
    private val trackStructures = mutableMapOf<String, TrackStructure>()
    private val structureAttempts = mutableMapOf<String, Int>()
    private val structureRetryAt = mutableMapOf<String, Long>()
    private val transitionPlans = mutableMapOf<String, TransitionPlan>()
    private val pairsWithoutPlan = mutableSetOf<String>()
    private val audioMetaCache = mutableMapOf<String, SongAudioMeta>()
    private var structureJob: Job? = null

    private fun nowMs(): Long = clock.elapsedNow().inWholeMilliseconds

    fun structureOf(videoId: String): TrackStructure? = trackStructures[videoId]

    // ========== AutoMix / DJ metadata ==========

    data class SongAudioMeta(
        val bpm: Int?,
        val key: String?,
        val keyScale: String?,
    )

    /**
     * Measures the given tracks in the background, one at a time, through the waveform reader's single
     * decode. Tidal's metadata is loaded first, so a plan is built from the tempo and key the fade will
     * use. A failed measurement is tried again after [STRUCTURE_RETRY_MS], at most
     * [STRUCTURE_MAX_ATTEMPTS] times a session; a job already running is left to finish.
     */
    internal fun measureTrackStructures(vararg videoIds: String) {
        if (structureJob?.isActive == true) return
        val now = nowMs()
        val wanted =
            videoIds.filter { id ->
                id.isNotBlank() &&
                    !trackStructures.containsKey(id) &&
                    !LiveStreamRegistry.isLive(id) &&
                    (structureRetryAt[id] ?: 0L) <= now &&
                    (structureAttempts[id] ?: 0) < STRUCTURE_MAX_ATTEMPTS
            }
        if (wanted.isEmpty()) return
        structureJob =
            coroutineScope.launch {
                for (id in wanted) {
                    loadAudioMetaIfNeeded(id)
                    structureAttempts[id] = (structureAttempts[id] ?: 0) + 1
                    structureRetryAt[id] = nowMs() + STRUCTURE_RETRY_MS
                    val structure =
                        try {
                            measure(id)
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            Logger.w(TAG, "AutoMix: could not measure $id: ${e.message}")
                            null
                        } ?: continue
                    // Measuring it can be what has fetched the track, and with it its tempo and key.
                    loadAudioMetaIfNeeded(id)
                    trackStructures[id] = structure
                }
            }
    }

    /** Where the fade from [currentVideoId] into [nextVideoId] sits, once both are measured. */
    internal fun transitionPlan(
        currentVideoId: String,
        nextVideoId: String,
    ): TransitionPlan? {
        val outgoing = trackStructures[currentVideoId] ?: return null
        val incoming = trackStructures[nextVideoId] ?: return null
        val key = "$currentVideoId>$nextVideoId"
        transitionPlans[key]?.let { return it }
        if (key in pairsWithoutPlan) return null
        val plan =
            TransitionPlanner.plan(
                outgoing,
                incoming,
                resolveAutoCrossfadeDurationMs(currentVideoId, nextVideoId).toLong(),
                calculateBpmSpeedRatio(currentVideoId, nextVideoId),
                audioMetaCache[currentVideoId]?.bpm,
                audioMetaCache[nextVideoId]?.bpm,
            )
        if (plan != null) transitionPlans[key] = plan else pairsWithoutPlan.add(key)
        Logger.d(TAG, "AutoMix plan $key: ${plan ?: "no clear drop, plain fade at the end"}")
        return plan
    }

    internal suspend fun loadAudioMetaIfNeeded(videoId: String) {
        if (videoId.isBlank() || audioMetaCache.containsKey(videoId)) return
        try {
            val format = streamRepository.getNewFormat(videoId).firstOrNull()
            if (format == null) {
                Logger.d(TAG, "AutoMix meta: no NewFormatEntity found for videoId=$videoId")
                return
            }
            if (format.bpm != null || format.musicKey != null) {
                audioMetaCache[videoId] = SongAudioMeta(format.bpm, format.musicKey, format.keyScale)
                Logger.d(TAG, "AutoMix meta loaded: videoId=$videoId, bpm=${format.bpm}, key=${format.musicKey} ${format.keyScale}")
            } else {
                Logger.d(TAG, "AutoMix meta: format exists but no bpm/key data for videoId=$videoId")
            }
        } catch (e: Exception) {
            Logger.w(TAG, "Failed to load AutoMix meta for $videoId: ${e.message}")
        }
    }

    internal fun getAutoTargetDurationMs(bpm: Int): Double {
        val clampedBpm = bpm.coerceIn(70, 170)
        return 30000.0 - (clampedBpm - 70) * 230.0
    }

    /**
     * The BPM a fade's length is worked out from: Tidal's, else the one measured from the waveform. The
     * measured one sets only the length (7 of 177 tracks measured off by far more than a rounding), never the
     * tempo match, which stays on Tidal's alone in [calculateBpmSpeedRatio].
     */
    internal fun bpmForFadeLength(videoId: String): Int? =
        audioMetaCache[videoId]?.bpm ?: trackStructures[videoId]?.bpm?.roundToInt()

    internal fun resolveAutoCrossfadeDurationMs(
        currentVideoId: String,
        nextVideoId: String,
    ): Int {
        val currentBpm = bpmForFadeLength(currentVideoId)
        val nextBpm = bpmForFadeLength(nextVideoId)
        if (currentBpm == null || nextBpm == null) return AUTO_FALLBACK_DURATION_MS
        if (currentBpm <= 0 || nextBpm <= 0) return AUTO_FALLBACK_DURATION_MS

        val beatMs = 60_000.0 / currentBpm
        val baseTargetMs = getAutoTargetDurationMs(currentBpm)

        val bpmGapFactor = calculateBpmGapDurationFactor(currentBpm, nextBpm)
        val keyGapFactor = calculateKeyGapDurationFactor(currentVideoId, nextVideoId)
        val adjustedTargetMs = baseTargetMs * bpmGapFactor * keyGapFactor

        val bestBeatCount =
            BEAT_COUNT_OPTIONS.minByOrNull { abs(it * beatMs - adjustedTargetMs) }
                ?: DEFAULT_BEAT_COUNT
        val duration = (bestBeatCount * beatMs).toInt()

        // Deliberately silent. This is a pure calculation, and the position poll calls it twice
        // every 200 ms — once through isCurrentTrackTooShortForCrossfade() and once to build the
        // trigger threshold — so logging here buried every other line in the terminal at ten a
        // second. The resolved value is logged where a crossfade actually starts instead.
        return duration.coerceIn(AUTO_MIN_DURATION_MS, AUTO_MAX_DURATION_MS)
    }

    internal fun calculateBpmGapDurationFactor(
        currentBpm: Int,
        nextBpm: Int,
    ): Double {
        if (currentBpm <= 0 || nextBpm <= 0) return 1.0
        var ratio = nextBpm.toDouble() / currentBpm.toDouble()
        while (ratio > 1.5) ratio /= 2.0
        while (ratio < 0.67) ratio *= 2.0
        val gapPercent = abs(1.0 - ratio)
        return 1.0 + gapPercent * BPM_GAP_DURATION_SCALE
    }

    internal fun calculateKeyGapDurationFactor(
        currentVideoId: String,
        nextVideoId: String,
    ): Double {
        val currentMeta = audioMetaCache[currentVideoId]
        val nextMeta = audioMetaCache[nextVideoId]
        val currentKey = currentMeta?.key ?: return UNKNOWN_GAP_DEFAULT_FACTOR
        val nextKey = nextMeta?.key ?: return UNKNOWN_GAP_DEFAULT_FACTOR

        // An unparseable key tells us nothing about compatibility — treat it like a missing
        // key instead of like a perfect match, otherwise it silently shortens the blend.
        val currentCamelot = keyToCamelot(currentKey, currentMeta.keyScale) ?: return UNKNOWN_GAP_DEFAULT_FACTOR
        val nextCamelot = keyToCamelot(nextKey, nextMeta.keyScale) ?: return UNKNOWN_GAP_DEFAULT_FACTOR

        val dist = camelotDistance(currentCamelot, nextCamelot)
        return when {
            dist <= 1 -> 1.0
            dist == 2 -> 1.1
            dist <= 4 -> 1.25
            else -> 1.4
        }
    }

    // ========== Camelot Wheel ==========

    internal data class CamelotCode(
        val number: Int,
        val isMinor: Boolean,
    ) {
        override fun toString(): String = "$number${if (isMinor) "A" else "B"}"
    }

    internal fun keyToCamelot(
        key: String,
        keyScale: String?,
    ): CamelotCode? {
        val semitone = keyToSemitone(key)
        if (semitone < 0) return null
        val isMinor = keyScale?.uppercase()?.contains("MIN") == true
        val minorCamelotByPitch = intArrayOf(5, 12, 7, 2, 9, 4, 11, 6, 1, 8, 3, 10)
        val majorCamelotByPitch = intArrayOf(8, 3, 10, 5, 12, 7, 2, 9, 4, 11, 6, 1)
        val number = if (isMinor) minorCamelotByPitch[semitone] else majorCamelotByPitch[semitone]
        return CamelotCode(number, isMinor)
    }

    internal fun camelotDistance(
        a: CamelotCode,
        b: CamelotCode,
    ): Int {
        val numberDiff = abs(a.number - b.number)
        val circularDist = minOf(numberDiff, 12 - numberDiff)
        val typeDiff = if (a.isMinor != b.isMinor) 1 else 0
        return circularDist + typeDiff
    }

    // Tidal spells accidentals out ("FSharp", "CSharp") instead of using symbols,
    // so the name is normalised before matching.
    internal fun keyToSemitone(key: String): Int {
        val normalized =
            key
                .trim()
                .replace("Sharp", "#", ignoreCase = true)
                .replace("Flat", "b", ignoreCase = true)
                .replaceFirstChar { it.uppercaseChar() }
        return when (normalized) {
            "C" -> 0; "C#", "Db" -> 1; "D" -> 2; "D#", "Eb" -> 3
            "E" -> 4; "F" -> 5; "F#", "Gb" -> 6; "G" -> 7
            "G#", "Ab" -> 8; "A" -> 9; "A#", "Bb" -> 10; "B" -> 11
            else -> -1
        }
    }

    companion object {
        /** Floor for the shortest track worth crossfading, in ms. */
        internal const val MIN_CROSSFADE_TRACK_MS = 20_000L

        internal const val AUTO_FALLBACK_DURATION_MS = 24000
        internal const val TAG = "IosAutoMix"
        internal const val STRUCTURE_RETRY_MS = 30_000L
        internal const val STRUCTURE_MAX_ATTEMPTS = 3
        internal const val AUTO_MIN_DURATION_MS = 15000
        internal const val AUTO_MAX_DURATION_MS = 45000
        internal val BEAT_COUNT_OPTIONS = intArrayOf(8, 16, 24, 32, 40, 48, 64, 80, 96)
        internal const val DEFAULT_BEAT_COUNT = 32
        internal const val BPM_GAP_DURATION_SCALE = 2.0
        internal const val UNKNOWN_GAP_DEFAULT_FACTOR = 1.25

        // DJ crossfade sigmoid steepness (higher = sharper S-curve transition)
        internal const val DJ_FILTER_SIGMOID_K = 6f

        // DJ crossfade filter frequency bounds
        internal const val LPF_START_HZ = 20000f // Low-pass starts wide open
        internal const val LPF_END_HZ = 200f // Low-pass ends muffled (keeps bass thump like Pioneer DJM)
        internal const val HPF_START_HZ = 2000f // High-pass starts lower — incoming track fills in faster
        internal const val HPF_END_HZ = 20f // High-pass ends wide open

        internal const val BPM_RATIO_MIN = 0.75f // Max 25% slower
        internal const val BPM_RATIO_MAX = 1.25f // Max 25% faster

        // Quantization step for the speed/pitch ramp. On Android this keeps SonicAudioProcessor
        // from popping on micro-adjustments; here it keeps us from issuing 50 near-identical
        // af-command/speed updates per crossfade.
        internal const val SPEED_PITCH_STEP = 0.02f

        // Front-loaded BPM/pitch ramp portion (fraction of crossfade duration).
        // Outgoing tempo reaches target within the first [BPM_RAMP_PORTION] of the
        // crossfade (smoothstep S-curve) and then holds for the remainder.
        // Must stay > 0 — the ramp divides by it.
        internal const val BPM_RAMP_PORTION = 0.6f

        /**
         * mpv's neutral `pitch-scale`. The desktop backend exposes no user pitch control (see
         * [playbackParameters]), so unlike Android — which multiplies the AutoMix ratio by
         * `internalPlaybackPitch` — the baseline here is simply 1.0.
         */
        internal const val NATURAL_PITCH_SCALE = 1.0f

        // ========== DJ crossfade math (ported from CrossfadeExoPlayerAdapter) ==========
        // In the companion: the audio tap sweeps the filter itself, buffer by buffer.

        /**
         * S-curve (sigmoid) function for DJ filter crossfade timing.
         * Keeps both tracks near full spectrum at the start and end, with a steep transition in the
         * middle — like a real DJ mixer crossfader.
         */
        internal fun sigmoid(
            t: Float,
            k: Float = DJ_FILTER_SIGMOID_K,
        ): Float = 1.0f / (1.0f + exp(-k * (t - 0.5f)))

        /**
         * Exponential interpolation between two values.
         * Frequency perception is logarithmic, so this produces a natural-sounding sweep.
         */
        internal fun exponentialInterpolate(
            start: Float,
            end: Float,
            t: Float,
        ): Float {
            if (start <= 0f || end <= 0f) return end
            return exp(ln(start) + (ln(end) - ln(start)) * t)
        }
    }

    internal fun lerp(
        start: Float,
        end: Float,
        t: Float,
    ): Float = start + (end - start) * t

    /** Quantize a speed/pitch value to the nearest [SPEED_PITCH_STEP] (2%). */
    internal fun quantize(value: Float): Float = (value / SPEED_PITCH_STEP).roundToInt() * SPEED_PITCH_STEP

    /**
     * Speed ratio applied to the OUTGOING track so its effective tempo matches the incoming one.
     * Returns 1.0 (no ramp) whenever BPM data is missing for either side.
     */
    internal fun calculateBpmSpeedRatio(
        currentVideoId: String,
        nextVideoId: String,
    ): Float {
        val currentMeta = audioMetaCache[currentVideoId]
        val nextMeta = audioMetaCache[nextVideoId]
        val currentBpm = currentMeta?.bpm
        val nextBpm = nextMeta?.bpm

        if (currentBpm == null || nextBpm == null) {
            Logger.d(
                TAG,
                "AutoMix BPM: missing data - current=$currentBpm (cached=${currentMeta != null}), " +
                    "next=$nextBpm (cached=${nextMeta != null})",
            )
            return 1.0f
        }
        if (currentBpm <= 0 || nextBpm <= 0) return 1.0f

        // Ratio is APPLIED to the outgoing player so its effective BPM matches the next track:
        //   outgoing_effective_BPM = currentBpm × ratio, want it to equal nextBpm
        //   → ratio = nextBpm / currentBpm
        var ratio = nextBpm.toFloat() / currentBpm.toFloat()

        // Normalize halftime/doubletime relationships (e.g. 140/70 → 1.0, 70/140 → 1.0)
        while (ratio > 1.5f) ratio /= 2f
        while (ratio < 0.67f) ratio *= 2f

        Logger.d(TAG, "AutoMix BPM: current=$currentBpm, next=$nextBpm, ratio=$ratio")

        // Only apply if the adjustment is within a safe range (avoids unnatural artifacts)
        return if (ratio in BPM_RATIO_MIN..BPM_RATIO_MAX) {
            quantize(ratio)
        } else {
            Logger.d(TAG, "AutoMix BPM: ratio $ratio outside safe range [$BPM_RATIO_MIN..$BPM_RATIO_MAX], skipping")
            1.0f
        }
    }

    /**
     * Pitch ratio applied to the OUTGOING track, using the Camelot Wheel for musically correct key
     * matching. Tries ±1 then ±2 semitone shifts and picks the smallest one that brings the Camelot
     * distance to ≤ 1. Returns 1.0 when the keys are already compatible, unknown, or no small shift
     * helps.
     */
    internal fun calculateKeyPitchRatio(
        currentVideoId: String,
        nextVideoId: String,
    ): Float {
        val currentMeta = audioMetaCache[currentVideoId]
        val nextMeta = audioMetaCache[nextVideoId]
        val currentKey = currentMeta?.key
        val nextKey = nextMeta?.key

        if (currentKey == null || nextKey == null) {
            Logger.d(
                TAG,
                "AutoMix Key: missing data - currentKey=$currentKey (cached=${currentMeta != null}), " +
                    "nextKey=$nextKey (cached=${nextMeta != null})",
            )
            return 1.0f
        }

        val currentCamelot = keyToCamelot(currentKey, currentMeta.keyScale)
        val nextCamelot = keyToCamelot(nextKey, nextMeta.keyScale)
        if (currentCamelot == null || nextCamelot == null) {
            Logger.d(
                TAG,
                "AutoMix Key: unknown key format - currentKey='$currentKey' ${currentMeta.keyScale}, " +
                    "nextKey='$nextKey' ${nextMeta.keyScale}",
            )
            return 1.0f
        }

        val dist = camelotDistance(currentCamelot, nextCamelot)
        Logger.d(
            TAG,
            "AutoMix Key: current=$currentKey ${currentMeta.keyScale} ($currentCamelot), " +
                "next=$nextKey ${nextMeta.keyScale} ($nextCamelot), camelotDist=$dist",
        )
        if (dist <= 1) {
            Logger.d(TAG, "AutoMix Key: compatible (dist=$dist), no shift")
            return 1.0f
        }

        val currentSemitone = keyToSemitone(currentKey)
        if (currentSemitone < 0) return 1.0f

        val isMinor = currentCamelot.isMinor
        //                                   C  C# D  D# E  F  F# G  G# A  A# B
        val minorCamelotByPitch = intArrayOf(5, 12, 7, 2, 9, 4, 11, 6, 1, 8, 3, 10)
        val majorCamelotByPitch = intArrayOf(8, 3, 10, 5, 12, 7, 2, 9, 4, 11, 6, 1)

        for (shift in intArrayOf(-1, 1, -2, 2)) {
            val shiftedSemitone = (currentSemitone + shift + 12) % 12
            val shiftedNumber =
                if (isMinor) minorCamelotByPitch[shiftedSemitone] else majorCamelotByPitch[shiftedSemitone]
            val shiftedCamelot = CamelotCode(shiftedNumber, isMinor)
            if (camelotDistance(shiftedCamelot, nextCamelot) <= 1) {
                val pitchRatio = exp(ln(2.0) * shift.toDouble() / 12.0).toFloat()
                Logger.d(
                    TAG,
                    "AutoMix Key: shift $shift semitones ($currentCamelot→$shiftedCamelot), ratio=$pitchRatio",
                )
                return pitchRatio
            }
        }

        Logger.d(TAG, "AutoMix Key: dist=$dist, no safe shift within ±2 semitones")
        return 1.0f
    }
}
