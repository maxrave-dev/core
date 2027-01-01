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

package com.maxrave.domain.repository

import com.maxrave.domain.data.entities.AutoEqEntryEntity
import com.maxrave.domain.data.model.autoeq.AutoEqCurve

interface AutoEqRepository {
    /** Cached profiles whose name matches [query]; a blank query returns the first [limit] rows. */
    suspend fun search(
        query: String,
        limit: Int = 60,
    ): List<AutoEqEntryEntity>

    /** How many profiles are cached. Zero means the index has never been downloaded. */
    suspend fun cachedCount(): Int

    /**
     * Bring the cached index up to date, downloading only when it has actually changed.
     *
     * Does nothing while the cache is inside its time-to-live unless [force]. Returns true when
     * rows were replaced, so a caller showing the old list knows to read it again.
     */
    suspend fun refreshIndex(force: Boolean = false): Boolean

    /**
     * Paths whose curve is already stored, so the picker can say which rows work with no
     * connection. Only headphones actually picked before are in here, so the set stays small.
     */
    suspend fun cachedCurvePaths(): Set<String>

    /** Fetch and parse one profile's curve, or null if it cannot be read. */
    suspend fun loadCurve(entry: AutoEqEntryEntity): AutoEqCurve?
}
