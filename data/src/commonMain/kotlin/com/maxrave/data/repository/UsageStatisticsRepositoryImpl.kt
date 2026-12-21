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

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import com.maxrave.domain.repository.UsageStatisticsRepository
import com.maxrave.domain.utils.Telemetry
import kotlinx.coroutines.flow.first
import kotlinx.datetime.TimeZone
import kotlinx.datetime.todayIn
import kotlinx.serialization.json.Json
import kotlin.time.Clock

/** [store] is this install's own file (`usage_statistics.preferences_pb`), which backups do not copy. */
internal class UsageStatisticsRepositoryImpl(
    private val store: DataStore<Preferences>,
) : UsageStatisticsRepository {
    override suspend fun reportSettings(groups: List<Pair<String, Map<String, String>>>) {
        val today = Clock.System.todayIn(TimeZone.UTC).toString()
        // Stored as "2026-12-09\n{json}": what went out today, so it can be taken back.
        val sentToday =
            store.data
                .first()[SETTINGS_SENT]
                ?.takeIf { it.substringBefore('\n') == today }
                ?.let { runCatching { Json.decodeFromString<Map<String, Map<String, String>>>(it.substringAfter('\n')) }.getOrNull() }
                .orEmpty()
        groups.forEach { (name, attributes) ->
            val before = sentToday[name]
            if (before == attributes) return@forEach
            before?.let { Telemetry.add(name, -1.0, it) }
            Telemetry.add(name, 1.0, attributes)
        }
        store.edit { it[SETTINGS_SENT] = today + "\n" + Json.encodeToString(groups.toMap()) }
    }

    private companion object {
        val SETTINGS_SENT = stringPreferencesKey("settings_sent")
    }
}
