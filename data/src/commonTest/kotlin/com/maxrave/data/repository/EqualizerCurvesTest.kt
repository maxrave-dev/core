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

package com.maxrave.data.repository

import com.maxrave.domain.data.player.AudioOutputKind
import com.maxrave.domain.data.player.EqualizerSettings
import com.maxrave.domain.data.player.OutputRef
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Which curve plays on which output, and where an edit of it lands. */
class EqualizerCurvesTest {
    private val speaker = OutputRef("speaker", "Phone", AudioOutputKind.DEVICE_SPEAKER)
    private val buds = OutputRef("bluetooth:Buds", "Buds", AudioOutputKind.BLUETOOTH)

    private val enabled = MutableStateFlow(true)
    private val perOutput = MutableStateFlow(true)
    private val activeOutput = MutableStateFlow<OutputRef?>(speaker)
    private val shared = MutableStateFlow(curve(1f))
    private val own = MutableStateFlow<Map<String, EqualizerSettings>>(emptyMap())
    private var outputsAsked = 0

    private val curves =
        EqualizerCurves(
            enabled = enabled,
            perOutput = perOutput,
            activeOutput = activeOutput.onEach { outputsAsked++ },
            shared = shared,
            ownCurve = { key -> own.map { it[key] } },
            saveShared = { shared.value = it.copy(output = null) },
            saveOwn = { key, curve -> own.value += key to curve.copy(output = null) },
        )

    private fun curve(db: Float) = EqualizerSettings(List(10) { db }, preampDb = -db, autoEqProfile = "")

    private val EqualizerSettings.db get() = bandsDb.first()

    @Test
    fun `an output with a curve of its own plays it`() =
        runBlocking {
            own.value = mapOf(speaker.key to curve(4f))
            val playing = curves.settings.first()
            assertEquals(4f, playing.db)
            assertEquals(speaker, playing.output)
            assertTrue(playing.editable)
        }

    @Test
    fun `an output without one plays the shared curve and starts its own on the first edit`() =
        runBlocking {
            val playing = curves.settings.first()
            assertEquals(1f, playing.db)
            assertEquals(speaker.key, playing.target)

            curves.update(playing.target) { it.copy(preampDb = -9f) }
            assertEquals(curve(1f), shared.value)
            // The rest of the shared curve came along.
            assertEquals(curve(1f).copy(preampDb = -9f), own.value[speaker.key])
            assertEquals(-9f, curves.settings.first().preampDb)
        }

    @Test
    fun `an edit lands on the output it was made on whatever is in use by then`() =
        runBlocking {
            own.value = mapOf(speaker.key to curve(2f), buds.key to curve(5f))
            val target = curves.settings.first().target
            activeOutput.value = buds
            curves.update(target) { it.copy(bandsDb = List(10) { 7f }) }
            assertEquals(7f, own.value.getValue(speaker.key).db)
            assertEquals(5f, own.value.getValue(buds.key).db)
            assertEquals(5f, curves.settings.first().db)
        }

    @Test
    fun `with the switch off everything reads and writes the shared curve and no output is asked for`() =
        runBlocking {
            own.value = mapOf(speaker.key to curve(4f))
            perOutput.value = false
            val playing = curves.settings.first()
            assertEquals(1f, playing.db)
            assertNull(playing.target)
            assertTrue(playing.editable)
            curves.update(playing.target) { curve(3f) }
            assertEquals(3f, shared.value.db)
            assertEquals(4f, own.value.getValue(speaker.key).db)
            assertEquals(0, outputsAsked)
        }

    @Test
    fun `with the equalizer off no output is asked for and nothing can be edited`() =
        runBlocking {
            own.value = mapOf(speaker.key to curve(4f))
            enabled.value = false
            val playing = curves.settings.first()
            assertEquals(1f, playing.db)
            assertTrue(playing.perOutput)
            assertFalse(playing.editable)
            assertEquals(0, outputsAsked)
        }

    @Test
    fun `the switch never shows on over a curve an edit would store as the shared one`() =
        runBlocking {
            perOutput.value = false
            val seen = mutableListOf<EqualizerSettings>()
            val collecting = launch { curves.settings.take(2).toList(seen) }
            while (seen.isEmpty()) yield()
            perOutput.value = true
            collecting.join()
            assertEquals(listOf(false to null, true to speaker.key), seen.map { it.perOutput to it.target })
        }

    @Test
    fun `an output not known yet plays the shared curve and cannot be edited`() =
        runBlocking {
            activeOutput.value = null
            val playing = curves.settings.first()
            assertEquals(1f, playing.db)
            assertNull(playing.output)
            assertFalse(playing.editable)
        }

    @Test
    fun `the name and the curve change in one step`() =
        runBlocking {
            own.value = mapOf(speaker.key to curve(2f), buds.key to curve(5f))
            val seen = mutableListOf<EqualizerSettings>()
            val collecting = launch { curves.settings.take(2).toList(seen) }
            while (seen.isEmpty()) yield()
            activeOutput.value = buds
            collecting.join()
            assertEquals(listOf(speaker to 2f, buds to 5f), seen.map { it.output to it.db })
        }

    @Test
    fun `two edits at once both land`() =
        runBlocking {
            val first = launch { curves.update(buds.key) { it.copy(preampDb = -6f) } }
            val second = launch { curves.update(buds.key) { it.copy(bandsDb = List(10) { 8f }) } }
            first.join()
            second.join()
            assertEquals(EqualizerSettings(List(10) { 8f }, -6f, ""), own.value[buds.key])
        }

    @Test
    fun `a curve survives being stored as text`() {
        val bands = listOf(1.5f, -2f, 0f)
        assertEquals(bands, EqualizerSettings.parseBands(EqualizerSettings.formatBands(bands)))
        assertEquals("", EqualizerSettings.formatBands(List(10) { 0f }))
        assertEquals(emptyList(), EqualizerSettings.parseBands(""))
        assertEquals("", EqualizerSettings.autoEqProfile("", bands))
        assertEquals("HD 600\n1.5,-2.0,0.0", EqualizerSettings.autoEqProfile("HD 600", bands))
    }
}
