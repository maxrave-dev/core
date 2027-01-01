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

import com.maxrave.data.db.datasource.LocalDataSource
import com.maxrave.domain.data.entities.EqualizerOutputEntity
import com.maxrave.domain.data.entities.EqualizerPresetEntity
import com.maxrave.domain.data.player.EqualizerSettings
import com.maxrave.domain.data.player.OutputRef
import com.maxrave.domain.data.player.toRef
import com.maxrave.domain.manager.DataStoreManager
import com.maxrave.domain.mediaservice.player.MediaPlayerInterface
import com.maxrave.domain.repository.EqualizerRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.IO
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlin.time.Clock

internal class EqualizerRepositoryImpl(
    private val localDataSource: LocalDataSource,
    private val dataStoreManager: DataStoreManager,
    player: MediaPlayerInterface,
) : EqualizerRepository {
    private val curves =
        EqualizerCurves(
            // The equalizer TYPE is not looked at: Android's player sends a flat curve for the system one by
            // itself, and a backup restored from Android can leave SYSTEM on a computer, where it means nothing.
            enabled = dataStoreManager.equalizerEnabled.map { it == DataStoreManager.TRUE },
            perOutput = dataStoreManager.equalizerPerOutput,
            activeOutput = player.activeOutput.map { it?.toRef() },
            shared = dataStoreManager.equalizerCurve,
            ownCurve = { key -> localDataSource.getEqualizerOutput(key).map { it?.toSettings() } },
            saveShared = dataStoreManager::setEqualizerCurve,
            saveOwn = { key, curve -> localDataSource.saveEqualizerOutput(curve.toEntity(key)) },
        )

    override val settings: Flow<EqualizerSettings> = curves.settings.flowOn(Dispatchers.IO)

    override val presets: Flow<List<EqualizerPresetEntity>> = localDataSource.getEqualizerPresets().flowOn(Dispatchers.IO)

    override suspend fun curveOf(target: String?): EqualizerSettings = withContext(Dispatchers.IO) { curves.stored(target) }

    override suspend fun update(
        target: String?,
        change: (EqualizerSettings) -> EqualizerSettings,
    ) = withContext(Dispatchers.IO) { curves.update(target, change) }

    override suspend fun savePreset(
        name: String,
        bandsDb: List<Float>,
        preampDb: Float,
    ) = withContext(Dispatchers.IO) {
        localDataSource.saveEqualizerPreset(
            EqualizerPresetEntity(
                name = name,
                bandsDb = EqualizerSettings.formatBands(bandsDb),
                preampDb = preampDb,
                savedAt = Clock.System.now().toEpochMilliseconds(),
            ),
        )
    }

    override suspend fun deletePreset(name: String) = withContext(Dispatchers.IO) { localDataSource.deleteEqualizerPreset(name) }
}

private fun EqualizerOutputEntity.toSettings() = EqualizerSettings(EqualizerSettings.parseBands(bandsDb), preampDb, autoEqProfile)

private fun EqualizerSettings.toEntity(outputKey: String) =
    EqualizerOutputEntity(outputKey, EqualizerSettings.formatBands(bandsDb), preampDb, autoEqProfile)

/**
 * Which curve plays, and where an edit of it goes. Only flows and functions, so a test can run it without
 * a database, a settings file or a player.
 *
 * An edit never asks which output is in use now: the caller names the one it was looking at, so an output
 * that changes while a finger is on the curve cannot redirect the edit.
 */
internal class EqualizerCurves(
    /** Nothing asks for the output while the equalizer is off. */
    enabled: Flow<Boolean>,
    perOutput: Flow<Boolean>,
    activeOutput: Flow<OutputRef?>,
    /** The curve of every output that has none of its own. */
    private val shared: Flow<EqualizerSettings>,
    /** One output's own curve; emits null, not nothing, while it has none. */
    private val ownCurve: (key: String) -> Flow<EqualizerSettings?>,
    private val saveShared: suspend (EqualizerSettings) -> Unit,
    private val saveOwn: suspend (key: String, curve: EqualizerSettings) -> Unit,
) {
    private val writeLock = Mutex()

    @OptIn(ExperimentalCoroutinesApi::class)
    val settings: Flow<EqualizerSettings> =
        combine(enabled, perOutput, ::Pair)
            .distinctUntilChanged()
            .flatMapLatest { (on, wanted) ->
                when {
                    !wanted -> shared
                    on -> activeOutput.distinctUntilChanged().flatMapLatest(::curveOf)
                    else -> curveOf(null)
                }
            }.distinctUntilChanged()

    private fun curveOf(output: OutputRef?): Flow<EqualizerSettings> =
        if (output == null) {
            shared.map { it.copy(perOutput = true, editable = false) }
        } else {
            // An output without a curve plays the shared one, but an edit made on it starts its own.
            combine(ownCurve(output.key), shared) { own, all -> (own ?: all).copy(output = output, perOutput = true) }
        }

    suspend fun stored(target: String?): EqualizerSettings = target?.let { ownCurve(it).first() } ?: shared.first()

    suspend fun update(
        target: String?,
        change: (EqualizerSettings) -> EqualizerSettings,
    ) = writeLock.withLock {
        val next = change(stored(target))
        if (target == null) saveShared(next) else saveOwn(target, next)
    }
}
