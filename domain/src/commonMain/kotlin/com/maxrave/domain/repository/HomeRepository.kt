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

import com.maxrave.domain.data.model.home.BrowsePage
import com.maxrave.domain.data.model.home.HomeItem
import com.maxrave.domain.data.model.home.chart.Chart
import com.maxrave.domain.data.model.mood.Mood
import com.maxrave.domain.data.model.mood.genre.GenreObject
import com.maxrave.domain.data.model.mood.moodmoments.MoodsMomentObject
import com.maxrave.domain.data.model.radiobuilder.RadioBuilder
import com.maxrave.domain.data.model.radiobuilder.RadioSeed
import com.maxrave.domain.utils.Resource
import kotlinx.coroutines.flow.Flow

interface HomeRepository {
    /**
     * @return Triple of continueParams, HomeItem List and the URL of the page background image
     * YouTube sends with Home (null when it sends none)
     */
    fun getHomeData(
        params: String? = null,
        viewString: String,
        songString: String,
    ): Flow<Resource<Triple<String?, List<HomeItem>, String?>>>

    fun getHomeDataContinue(
        continueParam: String,
        viewString: String,
        songString: String,
    ): Flow<Resource<Pair<String?, List<HomeItem>>>>

    fun getNewRelease(
        newReleaseString: String,
        musicVideoString: String,
    ): Flow<Resource<List<HomeItem>>>

    fun getChartData(countryCode: String = "KR"): Flow<Resource<Chart>>

    fun getMoodAndMomentsData(): Flow<Resource<Mood>>

    /**
     * Cover art for one browse category, or null when it cannot be resolved.
     *
     * The category list has no artwork field, so this costs a full category browse the first time
     * and is cached on disk afterwards. Call it lazily — one category at a time, as its tile
     * actually becomes visible — never for the whole list at once.
     */
    fun getMoodCategoryArtwork(params: String): Flow<String?>

    fun getGenreData(params: String): Flow<Resource<GenreObject>>

    fun getMoodData(params: String): Flow<Resource<MoodsMomentObject>>

    /**
     * The page a home section's "More" endpoint points to — see [BrowsePage]. [songString] is the
     * localized "Song" label, the same one the Home shelves are parsed with.
     */
    fun getBrowsePage(
        browseId: String,
        params: String?,
        songString: String,
    ): Flow<Resource<BrowsePage>>

    /** YouTube Music's radio builder: the seeds to pick from and the tuning page, in the app's language. */
    fun getRadioBuilder(): Flow<Resource<RadioBuilder>>

    /**
     * The `RDAT…` radio id for the picked seeds, tuned by [selectedChipIds] listed in the order
     * [RadioBuilder.sections] and their groups come in. Null without seeds. Played like any radio.
     */
    fun radioId(
        seedTokens: List<String>,
        selectedChipIds: List<String>,
    ): String?

    /** Genre seeds for the radio builder, from the radios of [videoIds]; empty when none answer. */
    suspend fun radioGenres(videoIds: List<String>): List<RadioSeed>
}