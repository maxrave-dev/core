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
