package com.maxrave.domain.repository

/** Usage statistics state that belongs to this install only: kept out of the settings file, so backups never carry it. */
interface UsageStatisticsRepository {
    /**
     * Sends the settings [groups] (event name to attributes) for today. A group sent earlier today with other values is
     * taken back (-1) before the new one goes (+1), so summed per UTC day each device counts once, under its last settings.
     */
    suspend fun reportSettings(groups: List<Pair<String, Map<String, String>>>)
}
