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

package com.maxrave.data.aitools

import com.maxrave.common.searchKey
import com.maxrave.data.mediaservice.OutputChoice
import com.maxrave.domain.data.entities.AutoEqEntryEntity
import com.maxrave.domain.data.model.aitools.AiToolAccess
import com.maxrave.domain.data.model.aitools.AiToolChange
import com.maxrave.domain.data.player.CrossfeedLevel
import com.maxrave.domain.data.player.EQUALIZER_PRESETS
import com.maxrave.domain.data.player.EqualizerPreset
import com.maxrave.domain.data.player.EqualizerSettings
import com.maxrave.domain.data.player.NightLevel
import com.maxrave.domain.data.player.ReverbPreset
import com.maxrave.domain.data.player.autoEqLabelFor
import com.maxrave.domain.data.player.equalizerPresetFor
import com.maxrave.domain.data.player.savedPresetFor
import com.maxrave.domain.manager.DataStoreManager
import com.maxrave.domain.mediaservice.handler.MediaPlayerHandler
import com.maxrave.domain.mediaservice.player.OutputSwitcher
import com.maxrave.domain.mediaservice.player.RemoteOutputs
import com.maxrave.domain.repository.AutoEqRepository
import com.maxrave.domain.repository.EqualizerRepository
import com.maxrave.domain.repository.ListenTogetherRepository
import com.maxrave.ktorext.network.AppNetwork
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.float
import kotlinx.serialization.json.int
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.put

private const val BANDS = 10
private const val CHOICES = 10
private const val OFF = "off"
private const val AUTO = "auto"

/** The lengths the settings page has a crossfade to choose from, but for auto. */
private val CROSSFADES = listOf(1, 2, 3, 5, 8, 10, 12, 15, 20, 30)
private val BAND_RANGE = -12.0..12.0
private val PREAMP_RANGE = -30.0..0.0
private val SPEED_RANGE = 0.2..2.0
private val PITCH_RANGE = -12..12

/** What a receiver decodes by itself, so the settings page locks it while one plays. */
private val LOCKED_BY_A_RECEIVER = setOf("night_mode", "eight_d", "crossfeed", "crossfade")

/** One pass of looking takes about 3 s. */
private val LOOK_LIMIT = 15.seconds
private const val SYSTEM_DEFAULT = "System default"

/** How it sounds, and where. */
internal class SoundTools(
    private val turn: Turn,
    private val handler: MediaPlayerHandler,
    private val equalizer: EqualizerRepository,
    private val autoEq: AutoEqRepository,
    private val outputChoice: OutputChoice,
    private val switcher: OutputSwitcher,
    private val room: ListenTogetherRepository,
    private val dataStore: DataStoreManager,
) {
    /** One setting: what a call asks of it, what it is, and how it gets another value. All in the values of the wire. */
    private class Part(
        val name: String,
        val ask: (ToolArguments) -> JsonPrimitive?,
        val read: suspend () -> JsonPrimitive,
        val write: suspend (JsonPrimitive) -> Unit,
    )

    private val crossfade =
        Part(
            "crossfade",
            ask = { arguments -> arguments["crossfade"]?.let(::crossfadeOf) },
            read = {
                val seconds = dataStore.crossfadeDuration.first() / 1_000
                when {
                    dataStore.crossfadeEnabled.first() != DataStoreManager.TRUE -> JsonPrimitive(OFF)
                    seconds == 0 -> JsonPrimitive(AUTO)
                    else -> JsonPrimitive(seconds)
                }
            },
            write = { value ->
                if (value.content != OFF) dataStore.setCrossfadeDuration((value.intOrNull ?: 0) * 1_000)
                dataStore.setCrossfadeEnabled(value.content != OFF)
            },
        )
    private val speed =
        Part(
            "speed",
            ask = { arguments -> arguments.decimal("speed", SPEED_RANGE)?.let { JsonPrimitive(it) } },
            read = { JsonPrimitive(dataStore.playbackSpeed.first()) },
            write = { dataStore.setPlaybackSpeed(it.float) },
        )
    private val pitch =
        Part(
            "pitch",
            ask = { arguments -> arguments.whole("pitch", PITCH_RANGE)?.let { JsonPrimitive(it) } },
            read = { JsonPrimitive(dataStore.pitch.first()) },
            write = { dataStore.setPitch(it.int) },
        )
    private val parts =
        listOf(
            levels(
                "night_mode",
                NightLevel.entries,
                dataStore.nightModeEnabled,
                dataStore.nightModeLevel,
                dataStore::setNightModeEnabled,
                dataStore::setNightModeLevel,
            ),
            levels(
                "crossfeed",
                CrossfeedLevel.entries,
                dataStore.crossfeedEnabled,
                dataStore.crossfeedLevel,
                dataStore::setCrossfeedEnabled,
                dataStore::setCrossfeedLevel,
            ),
            levels(
                "reverb",
                ReverbPreset.entries,
                dataStore.reverbEnabled.map { it == DataStoreManager.TRUE },
                dataStore.reverbPreset.map { stored -> ReverbPreset.entries.firstOrNull { it.name == stored } ?: ReverbPreset.HALL },
                dataStore::setReverbEnabled,
                dataStore::setReverbPreset,
            ),
            switch("delay", dataStore.delayEnabled, dataStore::setDelayEnabled),
            switch("eight_d", dataStore.eightDEnabled, dataStore::setEightDEnabled),
            speed,
            pitch,
            crossfade,
        )

    private fun switch(name: String, isOn: Flow<String>, set: suspend (Boolean) -> Unit) =
        Part(
            name,
            ask = { arguments -> arguments.flag(name)?.let { JsonPrimitive(it) } },
            read = { JsonPrimitive(isOn.first() == DataStoreManager.TRUE) },
            write = { set(it.boolean) },
        )

    private fun <T : Enum<T>> levels(
        name: String,
        entries: List<T>,
        isOn: Flow<Boolean>,
        level: Flow<T>,
        setOn: suspend (Boolean) -> Unit,
        setLevel: suspend (T) -> Unit,
    ) = Part(
        name,
        ask = { arguments -> arguments.word(name, listOf(OFF) + entries.map { it.name.lowercase() })?.let { JsonPrimitive(it) } },
        read = { JsonPrimitive(if (isOn.first()) level.first().name.lowercase() else OFF) },
        write = { value ->
            entries.firstOrNull { it.name.lowercase() == value.content }?.let { setLevel(it) }
            setOn(value.content != OFF)
        },
    )

    private fun crossfadeOf(value: JsonElement): JsonPrimitive {
        val asked = value as? JsonPrimitive
        val isWord = asked?.isString == true && (asked.content == OFF || asked.content == AUTO)
        val isLength = asked?.isString == false && asked.intOrNull in CROSSFADES
        return asked?.takeIf { isWord || isLength } ?: fail("crossfade takes \"off\", \"auto\" or seconds, one of: ${CROSSFADES.joinToString()}")
    }

    val tools =
        listOf(
            ToolEntry(
                aiTool(
                    "sound",
                    "Change how it sounds",
                    "Read or change the sound: the equalizer, a preset, the correction for a pair of headphones, night mode, 8D, reverb, crossfade, " +
                        "speed and pitch. Without arguments it only reads. preset, headphones and bands turn the equalizer on. " +
                        "What it was is given back as before: send that to take a change back.",
                    AiToolAccess.SOUND,
                    readOnly = false,
                    takes =
                        mapOf(
                            "equalizer" to takesFlag("The equalizer on or off"),
                            "preset" to
                                takesText("An equalizer preset by its name, one the user saved or one of: ${EQUALIZER_PRESETS.joinToString { it.name }}"),
                            "headphones" to
                                takesText(
                                    "The model of the user's headphones, to even out how they sound. Where several measurements fit, they are given " +
                                        "as choices and nothing is changed: send one of them back",
                                ),
                            "bands" to takesDecimals(BANDS, BAND_RANGE, "The equalizer in dB at 31, 62, 125, 250, 500, 1000, 2000, 4000, 8000 and 16000 Hz"),
                            "preamp" to takesDecimal(PREAMP_RANGE, "How much the equalizer turns everything down, in dB, to make room for what it raises"),
                            "night_mode" to takesWord(listOf(OFF, "light", "medium", "strong"), "Evens out loud and quiet"),
                            "eight_d" to takesFlag("Lets the music go around the head"),
                            "reverb" to takesWord(listOf(OFF, "room", "hall", "plate", "cathedral"), "The room it seems to play in"),
                            "delay" to takesFlag("An echo"),
                            "crossfeed" to takesWord(listOf(OFF, "light", "medium", "strong"), "Lets each ear hear some of the other side, for headphones"),
                            "crossfade" to
                                takesAny(
                                    "How songs go over into each other: \"off\", \"auto\", or a number of seconds, one of: ${CROSSFADES.joinToString()}",
                                    shape("string"),
                                    shape("integer"),
                                ),
                            "speed" to takesDecimal(SPEED_RANGE, "1 is as recorded. Not while crossfade is on"),
                            "pitch" to takesWhole(PITCH_RANGE, "In semitones, 0 is as recorded. Not while crossfade is on"),
                            "output" to takesText("Only with bands and preamp taken out of a before: the output they belong to, as before has it"),
                        ),
                ),
                ::sound,
            ),
            ToolEntry(
                aiTool(
                    "outputs",
                    "Where it plays",
                    "List the speakers and headphones of this computer and the players on the home network SimpMusic can play on, or play on one of them. " +
                        "Listing takes a few seconds.",
                    AiToolAccess.OUTPUTS,
                    readOnly = false,
                    takes = mapOf("use" to takesText("The name of the one to play on. Only lists them when left out")),
                ),
                ::outputs,
            ),
        )

    /** What a call brings for the equalizer; null is left as it is. */
    private class Curve(val bands: List<Float>?, val preamp: Float?, val profile: String? = null)

    /** Whose curve plays: [key] is null for the one all outputs share. Unknown while each has its own and nobody can say which is in use. */
    private class Target(val key: String?, val isKnown: Boolean) {
        val name get() = if (key == null) "all" else "device:$key"
    }

    private suspend fun target(): Target {
        if (!dataStore.equalizerPerOutput.first()) return Target(null, isKnown = true)
        val key = handler.player.readOutputKey()
        return Target(key, isKnown = key != null)
    }

    private suspend fun sound(call: ToolCall): JsonObject {
        val arguments = call.arguments
        val asked = parts.mapNotNull { part -> part.ask(arguments)?.let { part to it } }
        val switch = arguments.flag("equalizer")
        val preamp = arguments.decimal("preamp", PREAMP_RANGE)
        val sources = listOf("preset", "headphones", "bands").filter { arguments[it] != null }
        if (sources.size > 1) fail("Give only one of ${sources.joinToString()}")
        val source = sources.firstOrNull()
        val output = arguments.exact("output")
        if (output != null && (source == "preset" || source == "headphones" || source == null && preamp == null)) fail("output goes with bands and preamp")
        val curve =
            when (source) {
                "preset" -> preset(arguments.text("preset", 100).required("preset"), preamp)
                "headphones" -> {
                    val found = headphones(arguments.text("headphones", 300).required("headphones"))
                    if (found.size > 1) {
                        return buildJsonObject {
                            put("choices", texts(found.take(CHOICES).map { it.label() }))
                            put("note", "Nothing was changed. Ask which it is, or take the first, and send it back as headphones")
                        }
                    }
                    measured(found.single(), preamp)
                }
                "bands" -> Curve(arguments.decimals("bands", BANDS, BAND_RANGE), preamp)
                else -> preamp?.let { Curve(null, it) }
            }
        if (asked.isEmpty() && switch == null && curve == null) return JsonObject(told(target()))
        // Taking back a curve says nothing of the switch: the user may have turned it off since.
        val equalizerOn = switch ?: true.takeIf { source != null && output == null }
        return turn.take(call) { change(call, asked, equalizerOn, curve, output) }
    }

    private suspend fun change(
        call: ToolCall,
        asked: List<Pair<Part, JsonPrimitive>>,
        equalizerOn: Boolean?,
        curve: Curve?,
        output: String?,
    ): JsonObject {
        val isCasting = handler.castState.value.isRemote
        refuse(asked, isCasting)
        val target = target()
        if (curve != null) {
            if (!target.isKnown) fail("SimpMusic does not know yet which speaker plays, and each has a curve of its own. Nothing was changed")
            if (output != null && output != target.name) fail("That curve belongs to another output than the one in use. Nothing was changed")
        }
        val wasOn = dataStore.equalizerEnabled.first() == DataStoreManager.TRUE
        val changes = asked.map { (part, value) -> Triple(part, part.read(), value) }.filter { (_, now, value) -> now != value }

        val before = LinkedHashMap<String, JsonElement>()
        if (equalizerOn != null && equalizerOn != wasOn) before["equalizer"] = JsonPrimitive(wasOn)
        changes.forEach { (part, now, _) -> before[part.name] = now }

        // Asking which speaker plays can take a second.
        call.check()
        val fadeEnds = changes.any { (part, _, value) -> part === crossfade && value.content == OFF }
        // Speed and pitch are locked while songs fade into each other, so that ends first and begins last.
        changes.sortedBy { (part, _, _) -> if (part !== crossfade) 1 else if (fadeEnds) 0 else 2 }.forEach { (part, _, value) -> part.write(value) }
        if (curve != null) {
            equalizer.update(target.key) { old ->
                // Told from here, as it is replaced: the user can have moved a band a moment ago.
                if (curve.bands != null && curve.bands != old.allBands()) before["bands"] = old.allBands().toJson()
                if (curve.preamp != null && curve.preamp != old.preampDb) before["preamp"] = JsonPrimitive(old.preampDb)
                old.copy(
                    bandsDb = curve.bands ?: old.bandsDb,
                    preampDb = curve.preamp ?: old.preampDb,
                    autoEqProfile = curve.profile ?: old.autoEqProfile,
                )
            }
            if ("bands" in before || "preamp" in before) before["output"] = JsonPrimitive(target.name)
        }
        if (equalizerOn != null && equalizerOn != wasOn) dataStore.setEqualizerEnabled(equalizerOn)
        if (before.isNotEmpty()) call.tell(AiToolChange.SOUND_CHANGED)

        val notes =
            listOfNotNull(
                "Saved. The receiver plays on as it is: this is heard when this computer plays again".takeIf { isCasting },
                "The pitch may be heard only with a later song, once crossfade has let go".takeIf { fadeEnds && changes.any { it.first === pitch } },
            )
        val now = told(target)
        return buildJsonObject {
            now.forEach { (name, value) -> put(name, value) }
            put("before", JsonObject(before))
            if (notes.isNotEmpty()) put("note", notes.joinToString(". "))
        }
    }

    /** What the settings page and the menus would not let the user do either. */
    private suspend fun refuse(asked: List<Pair<Part, JsonPrimitive>>, isCasting: Boolean) {
        val names = asked.map { (part, _) -> part.name }
        if (isCasting) {
            names.firstOrNull { it in LOCKED_BY_A_RECEIVER }?.let { fail("$it is not available while SimpMusic plays on another device") }
        }
        if (asked.any { (part, value) -> part.name == "eight_d" && value.boolean } && !handler.player.eightDAvailable.value) {
            fail("8D is not available with this computer's audio engine")
        }
        if (speed.name in names || pitch.name in names) {
            if (room.room.value.inRoom) fail("Speed and pitch cannot be changed in a Listen Together room")
            val fades = dataStore.crossfadeEnabled.first() == DataStoreManager.TRUE
            val ends = asked.any { (part, value) -> part === crossfade && value.content == OFF }
            if (fades && !ends) fail("Speed and pitch cannot be changed while crossfade is on. Turn it off in the same call")
        }
    }

    private suspend fun told(target: Target): Map<String, JsonElement> {
        val all = LinkedHashMap<String, JsonElement>()
        all["equalizer"] = JsonPrimitive(dataStore.equalizerEnabled.first() == DataStoreManager.TRUE)
        if (target.isKnown) {
            val curve = equalizer.curveOf(target.key)
            val bands = curve.allBands()
            val preset = savedPresetFor(ownPresets(), bands, curve.preampDb) ?: equalizerPresetFor(bands)
            preset?.let { all["preset"] = JsonPrimitive(it.name) }
            autoEqLabelFor(curve.autoEqProfile, bands)?.let { all["headphones"] = JsonPrimitive(it) }
            all["bands"] = bands.toJson()
            all["preamp"] = JsonPrimitive(curve.preampDb)
        } else {
            all["equalizer_curve"] = JsonPrimitive("not known, as the speaker is not")
        }
        parts.forEach { all[it.name] = it.read() }
        return all
    }

    private fun EqualizerSettings.allBands(): List<Float> = List(BANDS) { bandsDb.getOrElse(it) { 0f } }

    private fun List<Float>.toJson() = JsonArray(map { JsonPrimitive(it) })

    private suspend fun ownPresets(): List<EqualizerPreset> =
        equalizer.presets.first().map { stored ->
            val bands = EqualizerSettings.parseBands(stored.bandsDb)
            EqualizerPreset(stored.name, List(BANDS) { bands.getOrElse(it) { 0f } }, stored.preampDb)
        }

    private suspend fun preset(name: String, preamp: Float?): Curve {
        // The user's own first, where one of the app's has the same name.
        val all = ownPresets() + EQUALIZER_PRESETS
        val sought = searchKey(name)
        val preset =
            all.firstOrNull { searchKey(it.name) == sought }
                ?: fail("There is no preset of that name. There are: ${all.map { it.name }.distinct().joinToString()}")
        return Curve(preset.bandsDb, preamp ?: preset.preampDb)
    }

    /** As the list in the window names a measurement: one model is often measured by several. */
    private fun AutoEqEntryEntity.label() = listOfNotNull(name, source, rig).joinToString(LABEL_GAP)

    private suspend fun headphones(text: String): List<AutoEqEntryEntity> {
        if (autoEq.cachedCount() == 0) {
            if (AppNetwork.current.offlineOnly) unreachable()
            autoEq.refreshIndex()
            if (autoEq.cachedCount() == 0) unreachable()
        }
        val found = autoEq.search(text.substringBefore(LABEL_GAP))
        found.firstOrNull { it.label() == text }?.let { return listOf(it) }
        return found.ifEmpty { fail("No headphones of that name are measured. Try the model without the maker, or part of it") }
    }

    private suspend fun measured(entry: AutoEqEntryEntity, preamp: Float?): Curve {
        if (AppNetwork.current.offlineOnly && entry.path !in autoEq.cachedCurvePaths()) unreachable()
        val curve = autoEq.loadCurve(entry) ?: unreachable()
        return Curve(
            List(BANDS) { curve.bandsDb.getOrElse(it) { 0f } },
            preamp ?: curve.preampDb,
            EqualizerSettings.autoEqProfile("${entry.name} · ${entry.source}", curve.bandsDb),
        )
    }

    /** Something music can go to. [id] is null for what the system has as its default. */
    private class Place(val id: String?, val name: String, val kind: String, val isReceiver: Boolean, val isActive: Boolean)

    /** Second, whether the computer's own are only those seen last: they are known through a song that is loaded here. */
    private suspend fun places(): Pair<List<Place>, Boolean> {
        val isRemote = RemoteOutputs.active.value != null || handler.castState.value.isRemote
        val read = handler.player.currentAudioOutputs()
        val here =
            (read ?: handler.player.audioOutputs.value).map {
                Place(it.id, it.name.ifBlank { SYSTEM_DEFAULT }, it.kind.name.lowercase(), isReceiver = false, isActive = it.isActive && !isRemote)
            }
        // The way back from a receiver, so it is there whatever else is known.
        val default = Place(null, SYSTEM_DEFAULT, "other", isReceiver = false, isActive = here.isEmpty() && !isRemote)
        val receivers = RemoteOutputs.lanDevices.value.map { Place(it.id, it.name, it.kind.name.lowercase(), isReceiver = true, isActive = it.connected) }
        return (if (here.any { it.name == SYSTEM_DEFAULT }) here else listOf(default) + here) + receivers to (read == null)
    }

    private suspend fun outputs(call: ToolCall): JsonObject {
        val use = call.arguments.text("use", 300)
        val isThrough = withTimeoutOrNull(LOOK_LIMIT) { switcher.look() } != null
        val (all, isOld) = places()
        if (use == null) {
            val items =
                all.map { place ->
                    buildJsonObject {
                        put("name", place.name)
                        put("kind", place.kind)
                        put("active", place.isActive)
                    }
                }
            return itemsJson(items, more = false) {
                if (isOld) put("computer", "as last seen")
                if (!isThrough) put("search", "not finished")
            }
        }
        val sought = searchKey(use)

        fun List<Place>.wanted() = filter { searchKey(it.name) == sought }
        val fitting = all.wanted()
        if (fitting.isEmpty()) fail("There is no output of that name. There are: ${all.joinToString { it.name }}")
        if (fitting.size > 1) fail("${fitting.size} outputs are called ${fitting.first().name}, so the user has to pick one in SimpMusic")
        var wasThere = false
        turn.take(call) {
            val place = places().first.wanted().singleOrNull() ?: fail("The outputs have changed. Look again")
            wasThere = place.isActive
            // Taking up the receiver that plays already would end its session first.
            if (!place.isActive) {
                call.check()
                if (!place.isReceiver) {
                    if (!outputChoice.select(place.id)) fail("The music has not come back to this computer yet")
                } else if (!switcher.connectLan(place.id.orEmpty())) {
                    fail("${place.name} did not take over")
                }
            }
        }
        return buildJsonObject {
            put("using", fitting.single().name)
            if (wasThere) put("note", "It played there already")
        }
    }

    private companion object {
        const val LABEL_GAP = " · "
    }
}
