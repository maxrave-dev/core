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

package com.maxrave.data.dataStore

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import com.maxrave.common.SELECTED_LANGUAGE
import com.maxrave.common.SUPPORTED_LANGUAGE
import com.maxrave.common.SponsorBlockType
import com.maxrave.domain.data.model.discord.DiscordSession
import com.maxrave.domain.data.model.lyrics.LyricsSource
import com.maxrave.domain.data.model.lyrics.LyricsSourceOrder
import com.maxrave.domain.data.model.lyrics.LyricsSourceSetting
import com.maxrave.domain.data.model.network.ProxyConfiguration
import com.maxrave.domain.data.player.CrossfeedLevel
import com.maxrave.domain.data.player.EightDDirection
import com.maxrave.domain.data.player.EightDEffect
import com.maxrave.domain.data.player.EqualizerSettings
import com.maxrave.domain.data.player.ModulationType
import com.maxrave.domain.data.player.NightLevel
import com.maxrave.domain.data.player.ReverbPreset
import com.maxrave.domain.manager.DataStoreManager
import com.maxrave.domain.manager.LibrefmSessionData
import com.maxrave.domain.manager.ListenBrainzSessionData
import com.maxrave.domain.manager.TealSessionData
import com.maxrave.domain.manager.DataStoreManager.Values.AI_PROVIDER_GEMINI
import com.maxrave.domain.manager.DataStoreManager.Values.FALSE
import com.maxrave.domain.manager.DataStoreManager.Values.GITHUB
import com.maxrave.domain.manager.DataStoreManager.Values.LOCAL_PLAYLIST_FILTER_OLDER_FIRST
import com.maxrave.domain.manager.DataStoreManager.Values.LONGEST_AGENT_INSTRUCTIONS
import com.maxrave.domain.manager.DataStoreManager.Values.PROXY_TYPE_HTTP
import com.maxrave.domain.manager.DataStoreManager.Values.PROXY_TYPE_SOCKS
import com.maxrave.domain.manager.DataStoreManager.Values.REPEAT_ALL
import com.maxrave.domain.manager.DataStoreManager.Values.REPEAT_MODE_OFF
import com.maxrave.domain.manager.DataStoreManager.Values.REPEAT_ONE
import com.maxrave.domain.manager.DataStoreManager.Values.SIMPMUSIC
import com.maxrave.domain.manager.DataStoreManager.Values.TRUE
import com.maxrave.logger.Logger
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import com.maxrave.common.QUALITY as COMMON_QUALITY

internal class DataStoreManagerImpl(
    private val settingsDataStore: DataStore<Preferences>,
) : DataStoreManager {
    override val appVersion: Flow<String> =
        settingsDataStore.data.map { preferences ->
            preferences[APP_VERSION] ?: ""
        }

    override suspend fun setAppVersion(version: String) {
        withContext(Dispatchers.IO) {
            settingsDataStore.edit { settings ->
                settings[APP_VERSION] = version
            }
        }
    }

    override val openAppTime: Flow<Int> =
        settingsDataStore.data.map { preferences ->
            preferences[OPEN_APP_TIME] ?: 0
        }

    override suspend fun openApp() {
        withContext(Dispatchers.IO) {
            settingsDataStore.edit { settings ->
                settings[OPEN_APP_TIME] = openAppTime.first() + 1
            }
        }
    }

    override suspend fun resetOpenAppTime() {
        withContext(Dispatchers.IO) {
            settingsDataStore.edit { settings ->
                settings[OPEN_APP_TIME] = 0
            }
        }
    }

    override suspend fun doneOpenAppTime() {
        withContext(Dispatchers.IO) {
            settingsDataStore.edit { settings ->
                settings[OPEN_APP_TIME] = 31
            }
        }
    }

    override val location: Flow<String> =
        settingsDataStore.data.map { preferences ->
            preferences[LOCATION] ?: "VN"
        }

    override suspend fun setLocation(location: String) {
        withContext(Dispatchers.IO) {
            settingsDataStore.edit { settings ->
                settings[LOCATION] = location
            }
        }
    }

    override val moodAndGenresCache: Flow<String?> =
        settingsDataStore.data.map { preferences ->
            preferences[MOOD_AND_GENRES_CACHE]
        }

    override suspend fun setMoodAndGenresCache(json: String) {
        withContext(Dispatchers.IO) {
            settingsDataStore.edit { settings ->
                settings[MOOD_AND_GENRES_CACHE] = json
            }
        }
    }

    override val moodArtworkCache: Flow<String?> =
        settingsDataStore.data.map { preferences ->
            preferences[MOOD_ARTWORK_CACHE]
        }

    override suspend fun setMoodArtworkCache(json: String) {
        withContext(Dispatchers.IO) {
            settingsDataStore.edit { settings ->
                settings[MOOD_ARTWORK_CACHE] = json
            }
        }
    }

    override val tasteProfile: Flow<String?> =
        settingsDataStore.data.map { preferences ->
            preferences[TASTE_PROFILE]
        }

    override suspend fun setTasteProfile(json: String?) {
        withContext(Dispatchers.IO) {
            settingsDataStore.edit { settings ->
                if (json == null) {
                    settings.remove(TASTE_PROFILE)
                } else {
                    settings[TASTE_PROFILE] = json
                }
            }
        }
    }

    override val quality: Flow<String> =
        settingsDataStore.data.map { preferences ->
            preferences[QUALITY] ?: COMMON_QUALITY.items[0].toString()
        }

    override suspend fun setQuality(quality: String) {
        withContext(Dispatchers.IO) {
            settingsDataStore.edit { settings ->
                settings[QUALITY] = quality
            }
        }
    }

    override val downloadQuality: Flow<String> =
        settingsDataStore.data.map { preferences ->
            preferences[DOWNLOAD_QUALITY] ?: COMMON_QUALITY.items[0].toString()
        }

    override suspend fun setDownloadQuality(quality: String) {
        withContext(Dispatchers.IO) {
            settingsDataStore.edit { settings ->
                settings[DOWNLOAD_QUALITY] = quality
            }
        }
    }

    override val videoDownloadQuality: Flow<String> =
        settingsDataStore.data.map { preferences ->
            preferences[VIDEO_DOWNLOAD_QUALITY] ?: "720p"
        }

    override suspend fun setVideoDownloadQuality(quality: String) {
        withContext(Dispatchers.IO) {
            settingsDataStore.edit { settings ->
                settings[VIDEO_DOWNLOAD_QUALITY] = quality
            }
        }
    }

    override val language: Flow<String> =
        settingsDataStore.data.map { preferences ->
            preferences[stringPreferencesKey(SELECTED_LANGUAGE)] ?: SUPPORTED_LANGUAGE.codes.first()
        }

    override fun getString(key: String): Flow<String?> =
        settingsDataStore.data.map { preferences ->
            preferences[stringPreferencesKey(key)]
        }

    override suspend fun putString(
        key: String,
        value: String,
    ) {
        // Off the caller's thread, like every other write here. DataStore runs an edit's transform in
        // the caller's context, so a write asked for from the main thread needs the main thread to
        // finish. When the player's runBlocking holds the main thread waiting on a later write, the two
        // wait on each other for good: an ANR at launch on 2026-10-10, when the remote config's
        // promos block was saved from the main-thread service scope as playback started.
        withContext(Dispatchers.IO) {
            settingsDataStore.edit { settings ->
                settings[stringPreferencesKey(key)] = value
            }
        }
    }

    override val loggedIn: Flow<String> =
        settingsDataStore.data.map { preferences ->
            preferences[LOGGED_IN] ?: FALSE
        }

    override val cookie: Flow<String> =
        settingsDataStore.data.map { preferences ->
            preferences[COOKIE] ?: ""
        }

    override val pageId: Flow<String> =
        settingsDataStore.data.map { preferences ->
            preferences[PAGE_ID] ?: ""
        }

    override val authUser: Flow<Int> =
        settingsDataStore.data.map { preferences ->
            preferences[AUTH_USER] ?: 0
        }

    override suspend fun setCookie(
        cookie: String,
        pageId: String?,
        authUser: Int,
    ) {
        withContext(Dispatchers.IO) {
            settingsDataStore.edit { settings ->
                settings[COOKIE] = cookie
                settings[PAGE_ID] = pageId ?: ""
                settings[AUTH_USER] = authUser
            }
        }
    }

    override suspend fun setLoggedIn(logged: Boolean) {
        withContext(Dispatchers.IO) {
            if (logged) {
                settingsDataStore.edit { settings ->
                    settings[LOGGED_IN] = TRUE
                }
            } else {
                settingsDataStore.edit { settings ->
                    settings[LOGGED_IN] = FALSE
                }
            }
        }
    }

    override val normalizeVolume: Flow<String> =
        settingsDataStore.data.map { preferences ->
            preferences[NORMALIZE_VOLUME] ?: FALSE
        }

    override suspend fun setNormalizeVolume(normalize: Boolean) {
        withContext(Dispatchers.IO) {
            if (normalize) {
                settingsDataStore.edit { settings ->
                    settings[NORMALIZE_VOLUME] = TRUE
                }
            } else {
                settingsDataStore.edit { settings ->
                    settings[NORMALIZE_VOLUME] = FALSE
                }
            }
        }
    }

    override val skipSilent: Flow<String> =
        settingsDataStore.data.map { preferences ->
            preferences[SKIP_SILENT] ?: FALSE
        }

    override suspend fun setSkipSilent(skip: Boolean) {
        withContext(Dispatchers.IO) {
            if (skip) {
                settingsDataStore.edit { settings ->
                    settings[SKIP_SILENT] = TRUE
                }
            } else {
                settingsDataStore.edit { settings ->
                    settings[SKIP_SILENT] = FALSE
                }
            }
        }
    }

    override val saveStateOfPlayback: Flow<String> =
        settingsDataStore.data.map { preferences ->
            preferences[SAVE_STATE_OF_PLAYBACK] ?: FALSE
        }

    override suspend fun setSaveStateOfPlayback(save: Boolean) {
        withContext(Dispatchers.IO) {
            if (save) {
                settingsDataStore.edit { settings ->
                    settings[SAVE_STATE_OF_PLAYBACK] = TRUE
                }
            } else {
                settingsDataStore.edit { settings ->
                    settings[SAVE_STATE_OF_PLAYBACK] = FALSE
                }
            }
        }
    }

    override val shuffleKey: Flow<String> =
        settingsDataStore.data.map { preferences ->
            preferences[SHUFFLE_KEY] ?: FALSE
        }
    override val repeatKey: Flow<String> =
        settingsDataStore.data.map { preferences ->
            preferences[REPEAT_KEY] ?: REPEAT_MODE_OFF
        }

    override suspend fun recoverShuffleAndRepeatKey(
        shuffle: Boolean,
        repeat: Int,
    ) {
        withContext(Dispatchers.IO) {
            if (shuffle) {
                settingsDataStore.edit { settings ->
                    settings[SHUFFLE_KEY] = TRUE
                }
            } else {
                settingsDataStore.edit { settings ->
                    settings[SHUFFLE_KEY] = FALSE
                }
            }
            settingsDataStore.edit { settings ->
                settings[REPEAT_KEY] =
                    when (repeat) {
                        1 -> REPEAT_ONE
                        2 -> REPEAT_ALL
                        0 -> REPEAT_MODE_OFF
                        else -> REPEAT_MODE_OFF
                    }
            }
        }
    }

    override val saveRecentSongAndQueue: Flow<String> =
        settingsDataStore.data.map { preferences ->
            preferences[SAVE_RECENT_SONG] ?: FALSE
        }

    override suspend fun setSaveRecentSongAndQueue(save: Boolean) {
        withContext(Dispatchers.IO) {
            if (save) {
                settingsDataStore.edit { settings ->
                    settings[SAVE_RECENT_SONG] = TRUE
                }
            } else {
                settingsDataStore.edit { settings ->
                    settings[SAVE_RECENT_SONG] = FALSE
                }
            }
        }
    }

    override val recentMediaId =
        settingsDataStore.data.map { preferences ->
            preferences[RECENT_SONG_MEDIA_ID_KEY] ?: ""
        }
    override val recentPosition =
        settingsDataStore.data.map { preferences ->
            preferences[RECENT_SONG_POSITION_KEY] ?: "0"
        }

    override val recentRowId =
        settingsDataStore.data.map { preferences ->
            preferences[RECENT_ROW_ID_KEY] ?: 0L
        }

    override suspend fun saveRecentSong(
        mediaId: String,
        position: Long,
        rowId: Long,
    ) {
        Logger.d("saveRecentSong", "$mediaId $position")
        withContext(Dispatchers.IO) {
            settingsDataStore.edit { settings ->
                settings[RECENT_SONG_MEDIA_ID_KEY] = mediaId
                settings[RECENT_SONG_POSITION_KEY] = position.toString()
                settings[RECENT_ROW_ID_KEY] = rowId
            }
        }
    }

    override val playlistFromSaved =
        settingsDataStore.data.map { preferences ->
            preferences[FROM_SAVED_PLAYLIST] ?: ""
        }

    override suspend fun setPlaylistFromSaved(playlist: String) {
        withContext(Dispatchers.IO) {
            settingsDataStore.edit { settings ->
                settings[FROM_SAVED_PLAYLIST] = playlist
            }
        }
    }

    override val sendBackToGoogle =
        settingsDataStore.data.map { preferences ->
            preferences[SEND_BACK_TO_GOOGLE] ?: FALSE
        }

    override suspend fun setSendBackToGoogle(send: Boolean) {
        withContext(Dispatchers.IO) {
            if (send) {
                settingsDataStore.edit { settings ->
                    settings[SEND_BACK_TO_GOOGLE] = TRUE
                }
            } else {
                settingsDataStore.edit { settings ->
                    settings[SEND_BACK_TO_GOOGLE] = FALSE
                }
            }
        }
    }

    override val sponsorBlockEnabled =
        settingsDataStore.data.map { preferences ->
            preferences[SPONSOR_BLOCK_ENABLED] ?: FALSE
        }

    override suspend fun setSponsorBlockEnabled(enabled: Boolean) {
        withContext(Dispatchers.IO) {
            if (enabled) {
                settingsDataStore.edit { settings ->
                    settings[SPONSOR_BLOCK_ENABLED] = TRUE
                }
            } else {
                settingsDataStore.edit { settings ->
                    settings[SPONSOR_BLOCK_ENABLED] = FALSE
                }
            }
        }
    }

    override suspend fun getSponsorBlockCategories(): ArrayList<String> {
        val list: ArrayList<String> = arrayListOf()
        for (category in SponsorBlockType.toList()) {
            if (getString(category.value).first() == TRUE) list.add(category.value)
        }
        return list
    }

    override suspend fun setSponsorBlockCategories(categories: ArrayList<String>) {
        withContext(Dispatchers.IO) {
            Logger.w("setSponsorBlockCategories", categories.toString())
            // Every category is written in ONE edit, keyed by `value` on both branches.
            //
            // The clearing branch used to key on `category.toString()`. SponsorBlockType is a sealed
            // class of data objects, so that is the object's NAME — "SPONSOR" — while the enabled
            // branch and [getSponsorBlockCategories] both use `value`, "sponsor". Unticking a
            // category therefore wrote FALSE to a key nobody reads and left the real one at TRUE:
            // the choice came back unchanged every time the dialog was reopened, and all nine
            // categories stayed on forever. Confirmed against a real settings store where every one
            // of the nine read TRUE.
            settingsDataStore.edit { settings ->
                SponsorBlockType.toList().forEach { category ->
                    settings[stringPreferencesKey(category.value)] =
                        if (categories.contains(category.value)) TRUE else FALSE
                }
            }
        }
    }

    override val enableTranslateLyric =
        settingsDataStore.data.map { preferences ->
            preferences[USE_TRANSLATION_LANGUAGE] ?: FALSE
        }

    override suspend fun setEnableTranslateLyric(enable: Boolean) {
        withContext(Dispatchers.IO) {
            if (enable) {
                settingsDataStore.edit { settings ->
                    settings[USE_TRANSLATION_LANGUAGE] = TRUE
                }
            } else {
                settingsDataStore.edit { settings ->
                    settings[USE_TRANSLATION_LANGUAGE] = FALSE
                }
            }
        }
    }

    // Every write to the settings file re-emits it (the playback position does every few seconds), and a new
    // list makes the app ask for the playing song's lyrics again, hence distinctUntilChanged.
    override val lyricsSources: Flow<List<LyricsSourceSetting>> =
        settingsDataStore.data
            .map { preferences ->
                LyricsSourceOrder.read(
                    stored = preferences[LYRICS_SOURCES],
                    mainProvider = preferences[LYRICS_PROVIDER] ?: SIMPMUSIC,
                    spotifyOn = preferences[SPOTIFY_LYRICS] == TRUE,
                )
            }.distinctUntilChanged()

    override suspend fun setLyricsSources(sources: List<LyricsSourceSetting>) {
        withContext(Dispatchers.IO) {
            settingsDataStore.edit { settings ->
                settings[LYRICS_SOURCES] = LyricsSourceOrder.write(sources)
                LyricsSourceOrder.mainProvider(sources)?.let { settings[LYRICS_PROVIDER] = it }
                sources.firstOrNull { it.source == LyricsSource.SPOTIFY }?.let { settings[SPOTIFY_LYRICS] = if (it.enabled) TRUE else FALSE }
            }
        }
    }

    override val preferWordSyncedLyrics: Flow<Boolean> =
        settingsDataStore.data.map { preferences -> preferences[LYRICS_PREFER_WORD_SYNC] == TRUE }.distinctUntilChanged()

    override suspend fun setPreferWordSyncedLyrics(prefer: Boolean) {
        withContext(Dispatchers.IO) {
            settingsDataStore.edit { settings ->
                settings[LYRICS_PREFER_WORD_SYNC] = if (prefer) TRUE else FALSE
            }
        }
    }

    override val youtubeTranscriptForVideos: Flow<Boolean> =
        settingsDataStore.data.map { preferences -> preferences[LYRICS_YOUTUBE_TRANSCRIPT_FOR_VIDEOS] == TRUE }.distinctUntilChanged()

    override suspend fun setYoutubeTranscriptForVideos(on: Boolean) {
        withContext(Dispatchers.IO) {
            settingsDataStore.edit { settings ->
                settings[LYRICS_YOUTUBE_TRANSCRIPT_FOR_VIDEOS] = if (on) TRUE else FALSE
            }
        }
    }

    override val youtubeAutoCaptions: Flow<Boolean> =
        settingsDataStore.data.map { preferences -> preferences[LYRICS_YOUTUBE_AUTO_CAPTIONS] == TRUE }.distinctUntilChanged()

    override suspend fun setYoutubeAutoCaptions(on: Boolean) {
        withContext(Dispatchers.IO) {
            settingsDataStore.edit { settings ->
                settings[LYRICS_YOUTUBE_AUTO_CAPTIONS] = if (on) TRUE else FALSE
            }
        }
    }

    override val translationLanguage =
        settingsDataStore.data.map { preferences ->
            val languageValue = language.first()
            preferences[TRANSLATION_LANGUAGE] ?: if (languageValue.length >= 2) {
                languageValue
                    .substring(0..1)
            } else {
                "en"
            }
        }

    override suspend fun setTranslationLanguage(language: String) {
        withContext(Dispatchers.IO) {
            settingsDataStore.edit { settings ->
                settings[TRANSLATION_LANGUAGE] = language
            }
        }
    }

    override val maxSongCacheSize =
        settingsDataStore.data.map { preferences ->
            preferences[MAX_SONG_CACHE_SIZE] ?: -1
        }

    override suspend fun setMaxSongCacheSize(size: Int) {
        withContext(Dispatchers.IO) {
            settingsDataStore.edit { settings ->
                settings[MAX_SONG_CACHE_SIZE] = size
            }
        }
    }

    override val watchVideoInsteadOfPlayingAudio =
        settingsDataStore.data.map { preferences ->
            preferences[WATCH_VIDEO_INSTEAD_OF_PLAYING_AUDIO] ?: FALSE
        }

    override suspend fun setWatchVideoInsteadOfPlayingAudio(watch: Boolean) {
        withContext(Dispatchers.IO) {
            if (watch) {
                settingsDataStore.edit { settings ->
                    settings[WATCH_VIDEO_INSTEAD_OF_PLAYING_AUDIO] = TRUE
                }
            } else {
                settingsDataStore.edit { settings ->
                    settings[WATCH_VIDEO_INSTEAD_OF_PLAYING_AUDIO] = FALSE
                }
            }
        }
    }

    override val radioAudioOnly =
        settingsDataStore.data.map { preferences ->
            preferences[RADIO_AUDIO_ONLY] ?: FALSE
        }

    override suspend fun setRadioAudioOnly(audioOnly: Boolean) {
        withContext(Dispatchers.IO) {
            settingsDataStore.edit { settings ->
                settings[RADIO_AUDIO_ONLY] = if (audioOnly) TRUE else FALSE
            }
        }
    }

    override val skipAiArtists =
        settingsDataStore.data.map { preferences ->
            preferences[SKIP_AI_ARTISTS] ?: FALSE
        }

    override suspend fun setSkipAiArtists(skip: Boolean) {
        withContext(Dispatchers.IO) {
            settingsDataStore.edit { settings ->
                settings[SKIP_AI_ARTISTS] = if (skip) TRUE else FALSE
            }
        }
    }

    override val skipDislikedSongs: Flow<Boolean> =
        settingsDataStore.data.map { preferences -> preferences[SKIP_DISLIKED_SONGS] == TRUE }.distinctUntilChanged()

    override suspend fun setSkipDislikedSongs(skip: Boolean) {
        withContext(Dispatchers.IO) {
            settingsDataStore.edit { settings ->
                settings[SKIP_DISLIKED_SONGS] = if (skip) TRUE else FALSE
            }
        }
    }

    override val pauseWhenMuted: Flow<Boolean> =
        settingsDataStore.data.map { preferences -> preferences[PAUSE_WHEN_MUTED] == TRUE }.distinctUntilChanged()

    override suspend fun setPauseWhenMuted(pause: Boolean) {
        withContext(Dispatchers.IO) {
            settingsDataStore.edit { settings ->
                settings[PAUSE_WHEN_MUTED] = if (pause) TRUE else FALSE
            }
        }
    }

    override val resumeLongTracks: Flow<Boolean> =
        settingsDataStore.data.map { preferences -> preferences[RESUME_LONG_TRACKS] != FALSE }.distinctUntilChanged()

    override suspend fun setResumeLongTracks(resume: Boolean) {
        withContext(Dispatchers.IO) {
            settingsDataStore.edit { settings ->
                settings[RESUME_LONG_TRACKS] = if (resume) TRUE else FALSE
            }
        }
    }

    override val playerVolume: Flow<Float> =
        settingsDataStore.data.map { preferences ->
            preferences[PLAYER_VOLUME] ?: 1.0f
        }

    override suspend fun setPlayerVolume(volume: Float) {
        withContext(Dispatchers.IO) {
            settingsDataStore.edit { settings ->
                settings[PLAYER_VOLUME] = volume.coerceIn(0f, 1f)
            }
        }
    }

    override val videoQuality =
        settingsDataStore.data.map { preferences ->
            preferences[VIDEO_QUALITY] ?: "720p"
        }

    override suspend fun setVideoQuality(quality: String) {
        withContext(Dispatchers.IO) {
            settingsDataStore.edit { settings ->
                settings[VIDEO_QUALITY] = quality
            }
        }
    }

    override val spdc =
        settingsDataStore.data.map { preferences ->
            preferences[SPDC] ?: ""
        }

    override suspend fun setSpdc(spdc: String) {
        withContext(Dispatchers.IO) {
            settingsDataStore.edit { settings ->
                settings[SPDC] = spdc
            }
        }
        // Every Spotify sign-in and sign-out path writes through here; the value itself never goes out.
        Logger.i("Auth", if (spdc.isEmpty()) "Spotify: sp_dc cleared" else "Spotify: sp_dc saved")
    }

    override val equalizerEnabled: Flow<String> =
        settingsDataStore.data.map { preferences ->
            preferences[EQUALIZER_ENABLED] ?: FALSE
        }

    override suspend fun setEqualizerEnabled(enabled: Boolean) {
        withContext(Dispatchers.IO) {
            settingsDataStore.edit { settings ->
                settings[EQUALIZER_ENABLED] = if (enabled) TRUE else FALSE
            }
        }
    }

    override val equalizerCurve: Flow<EqualizerSettings> =
        settingsDataStore.data
            .map { preferences ->
                EqualizerSettings(
                    bandsDb = EqualizerSettings.parseBands(preferences[EQUALIZER_BANDS].orEmpty()),
                    preampDb = preferences[EQUALIZER_PREAMP]?.toFloatOrNull() ?: 0f,
                    autoEqProfile = preferences[EQUALIZER_AUTOEQ_PROFILE].orEmpty(),
                )
            }.distinctUntilChanged()

    override suspend fun setEqualizerCurve(curve: EqualizerSettings) {
        withContext(Dispatchers.IO) {
            settingsDataStore.edit { settings ->
                settings[EQUALIZER_BANDS] = EqualizerSettings.formatBands(curve.bandsDb)
                settings[EQUALIZER_PREAMP] = curve.preampDb.toString()
                settings[EQUALIZER_AUTOEQ_PROFILE] = curve.autoEqProfile
            }
        }
    }

    override val equalizerType =
        settingsDataStore.data.map { preferences ->
            preferences[EQUALIZER_TYPE] ?: DataStoreManager.EQUALIZER_TYPE_BUILT_IN
        }

    override suspend fun setEqualizerType(type: String) {
        withContext(Dispatchers.IO) {
            settingsDataStore.edit { settings ->
                settings[EQUALIZER_TYPE] = type
            }
        }
    }

    override val equalizerAutoEqProfile: Flow<String> =
        settingsDataStore.data.map { preferences ->
            preferences[EQUALIZER_AUTOEQ_PROFILE] ?: ""
        }

    override val equalizerPerOutput: Flow<Boolean> = switch(EQUALIZER_PER_OUTPUT)

    override suspend fun setEqualizerPerOutput(enabled: Boolean) = store(EQUALIZER_PER_OUTPUT, if (enabled) TRUE else FALSE)

    override val delayEnabled: Flow<String> =
        settingsDataStore.data.map { preferences ->
            preferences[DELAY_ENABLED] ?: FALSE
        }

    override suspend fun setDelayEnabled(enabled: Boolean) {
        withContext(Dispatchers.IO) {
            settingsDataStore.edit { settings ->
                settings[DELAY_ENABLED] = if (enabled) TRUE else FALSE
            }
        }
    }

    override val delayTimeMs: Flow<Int> =
        settingsDataStore.data.map { preferences ->
            // Written as text like the preamp is, so a value that cannot be read back — hand
            // edited, or written by a build that stored something else here — falls to the
            // default instead of failing the whole preferences read on a typed key.
            preferences[DELAY_TIME_MS]?.toIntOrNull() ?: 400
        }

    override suspend fun setDelayTimeMs(timeMs: Int) {
        withContext(Dispatchers.IO) {
            settingsDataStore.edit { settings ->
                settings[DELAY_TIME_MS] = timeMs.toString()
            }
        }
    }

    override val delayFeedback: Flow<Float> =
        settingsDataStore.data.map { preferences ->
            preferences[DELAY_FEEDBACK]?.toFloatOrNull() ?: 0.45f
        }

    override suspend fun setDelayFeedback(feedback: Float) {
        withContext(Dispatchers.IO) {
            settingsDataStore.edit { settings ->
                settings[DELAY_FEEDBACK] = feedback.toString()
            }
        }
    }

    override val delayMix: Flow<Float> =
        settingsDataStore.data.map { preferences ->
            preferences[DELAY_MIX]?.toFloatOrNull() ?: 0.3f
        }

    override suspend fun setDelayMix(mix: Float) {
        withContext(Dispatchers.IO) {
            settingsDataStore.edit { settings ->
                settings[DELAY_MIX] = mix.toString()
            }
        }
    }

    override val reverbEnabled: Flow<String> =
        settingsDataStore.data.map { preferences ->
            preferences[REVERB_ENABLED] ?: FALSE
        }

    override suspend fun setReverbEnabled(enabled: Boolean) {
        withContext(Dispatchers.IO) {
            settingsDataStore.edit { settings ->
                settings[REVERB_ENABLED] = if (enabled) TRUE else FALSE
            }
        }
    }

    override val reverbPreset: Flow<String> =
        settingsDataStore.data.map { preferences ->
            // Handed back as the raw name: this layer has no business deciding what an unknown
            // room means, and the readers that build a filter out of it already have a default.
            preferences[REVERB_PRESET] ?: ReverbPreset.HALL.name
        }

    override suspend fun setReverbPreset(preset: ReverbPreset) {
        withContext(Dispatchers.IO) {
            settingsDataStore.edit { settings ->
                settings[REVERB_PRESET] = preset.name
            }
        }
    }

    override val reverbMix: Flow<Float> =
        settingsDataStore.data.map { preferences ->
            preferences[REVERB_MIX]?.toFloatOrNull() ?: 0.35f
        }

    override suspend fun setReverbMix(mix: Float) {
        withContext(Dispatchers.IO) {
            settingsDataStore.edit { settings ->
                settings[REVERB_MIX] = mix.toString()
            }
        }
    }

    override val eightDEnabled: Flow<String> =
        settingsDataStore.data.map { it[EIGHT_D_ENABLED] ?: FALSE }

    override suspend fun setEightDEnabled(enabled: Boolean) {
        settingsDataStore.edit { it[EIGHT_D_ENABLED] = if (enabled) TRUE else FALSE }
    }

    override val eightDDirection: Flow<String> =
        settingsDataStore.data.map { EightDDirection.fromStored(it[EIGHT_D_DIRECTION].orEmpty()).name }

    override suspend fun setEightDDirection(direction: EightDDirection) {
        settingsDataStore.edit { it[EIGHT_D_DIRECTION] = direction.name }
    }

    override val eightDPeriodSeconds: Flow<Float> =
        settingsDataStore.data.map {
            EightDEffect.normalizePeriod(it[EIGHT_D_PERIOD_SECONDS]?.toFloatOrNull() ?: EightDEffect.DEFAULT_PERIOD_SECONDS)
        }

    override suspend fun setEightDPeriodSeconds(seconds: Float) {
        settingsDataStore.edit { it[EIGHT_D_PERIOD_SECONDS] = EightDEffect.normalizePeriod(seconds).toString() }
    }

    override val modulationEnabled: Flow<Boolean> = switch(MODULATION_ENABLED)

    override suspend fun setModulationEnabled(enabled: Boolean) = store(MODULATION_ENABLED, if (enabled) TRUE else FALSE)

    override val modulationType: Flow<ModulationType> =
        settingsDataStore.data.map { ModulationType.fromStored(it[MODULATION_TYPE].orEmpty()) }.distinctUntilChanged()

    override suspend fun setModulationType(type: ModulationType) = store(MODULATION_TYPE, type.name)

    override val modulationSpeedHz: Flow<Float> = number(MODULATION_SPEED_HZ, 0.8f)

    override suspend fun setModulationSpeedHz(speedHz: Float) = store(MODULATION_SPEED_HZ, speedHz.toString())

    override val modulationDepth: Flow<Float> = number(MODULATION_DEPTH, 0.4f)

    override suspend fun setModulationDepth(depth: Float) = store(MODULATION_DEPTH, depth.toString())

    override val modulationMix: Flow<Float> = number(MODULATION_MIX, 0.5f)

    override suspend fun setModulationMix(mix: Float) = store(MODULATION_MIX, mix.toString())

    override val distortionEnabled: Flow<Boolean> = switch(DISTORTION_ENABLED)

    override suspend fun setDistortionEnabled(enabled: Boolean) = store(DISTORTION_ENABLED, if (enabled) TRUE else FALSE)

    override val distortionAmount: Flow<Float> = number(DISTORTION_AMOUNT, 0.3f)

    override suspend fun setDistortionAmount(amount: Float) = store(DISTORTION_AMOUNT, amount.toString())

    override val crossfeedEnabled: Flow<Boolean> = switch(CROSSFEED_ENABLED)

    override suspend fun setCrossfeedEnabled(enabled: Boolean) = store(CROSSFEED_ENABLED, if (enabled) TRUE else FALSE)

    override val crossfeedLevel: Flow<CrossfeedLevel> =
        settingsDataStore.data.map { CrossfeedLevel.fromStored(it[CROSSFEED_LEVEL].orEmpty()) }.distinctUntilChanged()

    override suspend fun setCrossfeedLevel(level: CrossfeedLevel) = store(CROSSFEED_LEVEL, level.name)

    override val nightModeEnabled: Flow<Boolean> = switch(NIGHT_MODE_ENABLED)

    override suspend fun setNightModeEnabled(enabled: Boolean) = store(NIGHT_MODE_ENABLED, if (enabled) TRUE else FALSE)

    override val nightModeLevel: Flow<NightLevel> =
        settingsDataStore.data.map { NightLevel.fromStored(it[NIGHT_MODE_LEVEL].orEmpty()) }.distinctUntilChanged()

    override suspend fun setNightModeLevel(level: NightLevel) = store(NIGHT_MODE_LEVEL, level.name)

    override val outputMixEnabled: Flow<Boolean> = switch(OUTPUT_MIX_ENABLED)

    override suspend fun setOutputMixEnabled(enabled: Boolean) = store(OUTPUT_MIX_ENABLED, if (enabled) TRUE else FALSE)

    // On until changed: the switch above says "mono and balance", so the first flick has to do something.
    override val outputMono: Flow<Boolean> =
        settingsDataStore.data.map { it[OUTPUT_MONO] != FALSE }.distinctUntilChanged()

    override suspend fun setOutputMono(mono: Boolean) = store(OUTPUT_MONO, if (mono) TRUE else FALSE)

    override val outputBalance: Flow<Float> = number(OUTPUT_BALANCE, 0f)

    override suspend fun setOutputBalance(balance: Float) = store(OUTPUT_BALANCE, balance.toString())

    private fun switch(key: Preferences.Key<String>): Flow<Boolean> =
        settingsDataStore.data.map { it[key] == TRUE }.distinctUntilChanged()

    private fun number(
        key: Preferences.Key<String>,
        default: Float,
    ): Flow<Float> = settingsDataStore.data.map { it[key]?.toFloatOrNull() ?: default }.distinctUntilChanged()

    private suspend fun store(
        key: Preferences.Key<String>,
        value: String,
    ) {
        withContext(Dispatchers.IO) { settingsDataStore.edit { it[key] = value } }
    }

    override val syncFollowToYouTube: Flow<String> =
        settingsDataStore.data.map { preferences ->
            preferences[SYNC_FOLLOW_TO_YOUTUBE] ?: FALSE
        }

    override suspend fun setSyncFollowToYouTube(enabled: Boolean) {
        withContext(Dispatchers.IO) {
            settingsDataStore.edit { settings ->
                settings[SYNC_FOLLOW_TO_YOUTUBE] = if (enabled) TRUE else FALSE
            }
        }
    }

    override val spotifyLyrics: Flow<String> =
        settingsDataStore.data.map { preferences ->
            preferences[SPOTIFY_LYRICS] ?: FALSE
        }

    override suspend fun setSpotifyLyrics(spotifyLyrics: Boolean) {
        withContext(Dispatchers.IO) {
            if (spotifyLyrics) {
                settingsDataStore.edit { settings ->
                    settings[SPOTIFY_LYRICS] = TRUE
                }
            } else {
                settingsDataStore.edit { settings ->
                    settings[SPOTIFY_LYRICS] = FALSE
                }
            }
        }
    }

    override val spotifyCanvas: Flow<String> =
        settingsDataStore.data.map { preferences ->
            preferences[SPOTIFY_CANVAS] ?: FALSE
        }

    override suspend fun setSpotifyCanvas(spotifyCanvas: Boolean) {
        withContext(Dispatchers.IO) {
            if (spotifyCanvas) {
                settingsDataStore.edit { settings ->
                    settings[SPOTIFY_CANVAS] = TRUE
                }
            } else {
                settingsDataStore.edit { settings ->
                    settings[SPOTIFY_CANVAS] = FALSE
                }
            }
        }
    }

    override val amAnimatedArtwork: Flow<String> =
        settingsDataStore.data.map { preferences ->
            preferences[AM_ANIMATED_ARTWORK] ?: FALSE
        }

    override suspend fun setAMAnimatedArtwork(enabled: Boolean) {
        withContext(Dispatchers.IO) {
            settingsDataStore.edit { settings ->
                settings[AM_ANIMATED_ARTWORK] = if (enabled) TRUE else FALSE
            }
        }
    }

    override val spotifyClientToken: Flow<String> =
        settingsDataStore.data.map { preferences ->
            preferences[SPOTIFY_CLIENT_TOKEN] ?: ""
        }

    override suspend fun setSpotifyClientToken(token: String) {
        withContext(Dispatchers.IO) {
            settingsDataStore.edit { settings ->
                settings[SPOTIFY_CLIENT_TOKEN] = token
            }
        }
    }

    override val spotifyClientTokenExpires: Flow<Long> =
        settingsDataStore.data.map { preferences ->
            preferences[SPOTIFY_CLIENT_TOKEN_EXPIRES] ?: 0
        }

    override suspend fun setSpotifyClientTokenExpires(expires: Long) {
        withContext(Dispatchers.IO) {
            settingsDataStore.edit { settings ->
                settings[SPOTIFY_CLIENT_TOKEN_EXPIRES] = expires
            }
        }
    }

    // Fallback "" (blank) on purpose: credentials are not hard-coded in source — they come
    // only from the remote config. CommonRepositoryImpl pushes a value into YouTube only when
    // non-blank, so an empty cache simply leaves TIDAL disabled until the first fetch.
    override val tidalClientId: Flow<String> =
        settingsDataStore.data.map { preferences ->
            preferences[TIDAL_CLIENT_ID] ?: ""
        }

    override suspend fun setTidalClientId(value: String) {
        withContext(Dispatchers.IO) {
            settingsDataStore.edit { settings ->
                settings[TIDAL_CLIENT_ID] = value
            }
        }
    }

    override val tidalClientSecret: Flow<String> =
        settingsDataStore.data.map { preferences ->
            preferences[TIDAL_CLIENT_SECRET] ?: ""
        }

    override suspend fun setTidalClientSecret(value: String) {
        withContext(Dispatchers.IO) {
            settingsDataStore.edit { settings ->
                settings[TIDAL_CLIENT_SECRET] = value
            }
        }
    }

    override val spotifyPersonalToken: Flow<String> =
        settingsDataStore.data.map { preferences ->
            preferences[SPOTIFY_PERSONAL_TOKEN] ?: ""
        }

    override suspend fun setSpotifyPersonalToken(token: String) {
        withContext(Dispatchers.IO) {
            settingsDataStore.edit { settings ->
                settings[SPOTIFY_PERSONAL_TOKEN] = token
            }
        }
    }

    override val spotifyPersonalTokenExpires: Flow<Long> =
        settingsDataStore.data.map { preferences ->
            preferences[SPOTIFY_PERSONAL_TOKEN_EXPIRES] ?: 0
        }

    override suspend fun setSpotifyPersonalTokenExpires(expires: Long) {
        withContext(Dispatchers.IO) {
            settingsDataStore.edit { settings ->
                settings[SPOTIFY_PERSONAL_TOKEN_EXPIRES] = expires
            }
        }
    }

    override val homeLimit: Flow<Int> =
        settingsDataStore.data.map { preferences ->
            preferences[HOME_LIMIT] ?: 5
        }

    override suspend fun setHomeLimit(limit: Int) {
        withContext(Dispatchers.IO) {
            settingsDataStore.edit { settings ->
                settings[HOME_LIMIT] = limit
            }
        }
    }

    override val chartKey =
        settingsDataStore.data.map { preferences ->
            preferences[CHART_KEY] ?: "ZZ"
        }

    override suspend fun setChartKey(key: String) {
        withContext(Dispatchers.IO) {
            settingsDataStore.edit { settings ->
                settings[CHART_KEY] = key
            }
        }
    }

    override val themeMode =
        settingsDataStore.data.map { preferences ->
            preferences[THEME_MODE] ?: DataStoreManager.THEME_MODE_DARK
        }

    override suspend fun setThemeMode(mode: String) {
        withContext(Dispatchers.IO) {
            settingsDataStore.edit { settings ->
                settings[THEME_MODE] = mode
            }
        }
    }

    override val themeColorSource =
        settingsDataStore.data.map { preferences ->
            preferences[THEME_COLOR_SOURCE] ?: DataStoreManager.THEME_COLOR_DEFAULT
        }

    override suspend fun setThemeColorSource(source: String) {
        withContext(Dispatchers.IO) {
            settingsDataStore.edit { settings ->
                settings[THEME_COLOR_SOURCE] = source
            }
        }
    }

    override val customThemeColor =
        settingsDataStore.data.map { preferences ->
            preferences[CUSTOM_THEME_COLOR] ?: DataStoreManager.DEFAULT_THEME_COLOR_HEX
        }

    override suspend fun setCustomThemeColor(argbHex: String) {
        withContext(Dispatchers.IO) {
            settingsDataStore.edit { settings ->
                settings[CUSTOM_THEME_COLOR] = argbHex
            }
        }
    }

    override val nowPlayingStyle =
        settingsDataStore.data.map { preferences ->
            preferences[NOW_PLAYING_STYLE] ?: DataStoreManager.NOW_PLAYING_STYLE_SPOTIFY
        }

    override suspend fun setNowPlayingStyle(style: String) {
        withContext(Dispatchers.IO) {
            settingsDataStore.edit { settings ->
                settings[NOW_PLAYING_STYLE] = style
            }
        }
    }

    override val lyricsStyle =
        settingsDataStore.data.map { preferences ->
            preferences[LYRICS_STYLE] ?: DataStoreManager.LYRICS_STYLE_CLASSIC
        }

    override suspend fun setLyricsStyle(style: String) {
        withContext(Dispatchers.IO) {
            settingsDataStore.edit { settings ->
                settings[LYRICS_STYLE] = style
            }
        }
    }

    override val romanizationLanguages =
        settingsDataStore.data.map { preferences ->
            preferences[ROMANIZATION_LANGUAGES] ?: ""
        }

    override suspend fun setRomanizationLanguages(languages: String) {
        withContext(Dispatchers.IO) {
            settingsDataStore.edit { settings ->
                settings[ROMANIZATION_LANGUAGES] = languages
            }
        }
    }

    override val lyricsOffsetMs =
        settingsDataStore.data.map { preferences ->
            preferences[LYRICS_OFFSET_MS] ?: 0
        }

    override suspend fun setLyricsOffsetMs(offsetMs: Int) {
        withContext(Dispatchers.IO) {
            settingsDataStore.edit { settings ->
                settings[LYRICS_OFFSET_MS] = offsetMs
            }
        }
    }

    override val usingProxy =
        settingsDataStore.data.map { preferences ->
            preferences[USING_PROXY] ?: FALSE
        }

    override suspend fun setUsingProxy(usingProxy: Boolean) {
        withContext(Dispatchers.IO) {
            if (usingProxy) {
                settingsDataStore.edit { settings ->
                    settings[USING_PROXY] = TRUE
                }
            } else {
                settingsDataStore.edit { settings ->
                    settings[USING_PROXY] = FALSE
                }
            }
        }
    }

    override val proxyType =
        settingsDataStore.data
            .map { preferences ->
                preferences[PROXY_TYPE]
            }.map {
                when (it) {
                    PROXY_TYPE_HTTP -> DataStoreManager.ProxyType.PROXY_TYPE_HTTP
                    PROXY_TYPE_SOCKS -> DataStoreManager.ProxyType.PROXY_TYPE_SOCKS
                    else -> DataStoreManager.ProxyType.PROXY_TYPE_HTTP
                }
            }

    override suspend fun setProxyType(proxyType: DataStoreManager.ProxyType) {
        withContext(Dispatchers.IO) {
            settingsDataStore.edit { settings ->
                settings[PROXY_TYPE] =
                    when (proxyType) {
                        DataStoreManager.ProxyType.PROXY_TYPE_HTTP -> PROXY_TYPE_HTTP
                        DataStoreManager.ProxyType.PROXY_TYPE_SOCKS -> PROXY_TYPE_SOCKS
                    }
            }
        }
    }

    override val proxyHost =
        settingsDataStore.data.map { preferences ->
            preferences[PROXY_HOST] ?: ""
        }

    override suspend fun setProxyHost(proxyHost: String) {
        withContext(Dispatchers.IO) {
            settingsDataStore.edit { settings ->
                settings[PROXY_HOST] = proxyHost
            }
        }
    }

    override val proxyPort =
        settingsDataStore.data.map { preferences ->
            preferences[PROXY_PORT] ?: 8000
        }

    override suspend fun setProxyPort(proxyPort: Int) {
        withContext(Dispatchers.IO) {
            settingsDataStore.edit { settings ->
                settings[PROXY_PORT] = proxyPort
            }
        }
    }

    override val proxyUsername =
        settingsDataStore.data.map { preferences ->
            preferences[PROXY_USERNAME] ?: ""
        }

    override suspend fun setProxyUsername(proxyUsername: String) {
        withContext(Dispatchers.IO) {
            settingsDataStore.edit { settings ->
                settings[PROXY_USERNAME] = proxyUsername
            }
        }
    }

    override val proxyPassword =
        settingsDataStore.data.map { preferences ->
            preferences[PROXY_PASSWORD] ?: ""
        }

    override suspend fun setProxyPassword(proxyPassword: String) {
        withContext(Dispatchers.IO) {
            settingsDataStore.edit { settings ->
                settings[PROXY_PASSWORD] = proxyPassword
            }
        }
    }

    override fun getJVMProxy(): ProxyConfiguration? =
        runBlocking {
            try {
                if (usingProxy.first() == TRUE) {
                    val proxyType = proxyType.first()
                    val proxyHost = proxyHost.first()
                    val proxyPort = proxyPort.first()
                    val proxyUsername = proxyUsername.first()
                    val proxyPassword = proxyPassword.first()
                    return@runBlocking ProxyConfiguration(
                        proxyHost,
                        proxyPort,
                        proxyType,
                        proxyUsername.ifEmpty { null },
                        proxyPassword.ifEmpty { null },
                    )
                } else {
                    return@runBlocking null
                }
            } catch (e: Exception) {
                e.printStackTrace()
                return@runBlocking null
            }
        }

    override val endlessQueue =
        settingsDataStore.data.map { preferences ->
            preferences[ENDLESS_QUEUE] ?: FALSE
        }

    override suspend fun setEndlessQueue(endlessQueue: Boolean) {
        withContext(Dispatchers.IO) {
            if (endlessQueue) {
                settingsDataStore.edit { settings ->
                    settings[ENDLESS_QUEUE] = TRUE
                }
            } else {
                settingsDataStore.edit { settings ->
                    settings[ENDLESS_QUEUE] = FALSE
                }
            }
        }
    }

    override val keepYouTubePlaylistOffline: Flow<String> =
        settingsDataStore.data.map { preferences ->
            preferences[KEEP_YOUTUBE_PLAYLIST_OFFLINE] ?: FALSE
        }

    override suspend fun setKeepYouTubePlaylistOffline(keep: Boolean) {
        withContext(Dispatchers.IO) {
            if (keep) {
                settingsDataStore.edit { settings ->
                    settings[KEEP_YOUTUBE_PLAYLIST_OFFLINE] = TRUE
                }
            } else {
                settingsDataStore.edit { settings ->
                    settings[KEEP_YOUTUBE_PLAYLIST_OFFLINE] = FALSE
                }
            }
        }
    }

    override val combineLocalAndYouTubeLiked: Flow<String> =
        settingsDataStore.data.map { preferences ->
            preferences[COMBINE_LOCAL_AND_YOUTUBE_LIKED] ?: FALSE
        }

    override suspend fun setCombineLocalAndYouTubeLiked(combine: Boolean) {
        withContext(Dispatchers.IO) {
            if (combine) {
                settingsDataStore.edit { settings ->
                    settings[COMBINE_LOCAL_AND_YOUTUBE_LIKED] = TRUE
                }
            } else {
                settingsDataStore.edit { settings ->
                    settings[COMBINE_LOCAL_AND_YOUTUBE_LIKED] = FALSE
                }
            }
        }
    }

    override val shouldShowLogInRequiredAlert =
        settingsDataStore.data.map { preferences ->
            preferences[SHOULD_SHOW_LOG_IN_REQUIRED_ALERT] ?: TRUE
        }

    override suspend fun setShouldShowLogInRequiredAlert(shouldShow: Boolean) {
        withContext(Dispatchers.IO) {
            if (shouldShow) {
                settingsDataStore.edit { settings ->
                    settings[SHOULD_SHOW_LOG_IN_REQUIRED_ALERT] = TRUE
                }
            } else {
                settingsDataStore.edit { settings ->
                    settings[SHOULD_SHOW_LOG_IN_REQUIRED_ALERT] = FALSE
                }
            }
        }
    }

    override val autoCheckForUpdates =
        settingsDataStore.data.map { preferences ->
            preferences[AUTO_CHECK_FOR_UPDATES] ?: TRUE
        }

    override suspend fun setAutoCheckForUpdates(autoCheck: Boolean) {
        withContext(Dispatchers.IO) {
            if (autoCheck) {
                settingsDataStore.edit { settings ->
                    settings[AUTO_CHECK_FOR_UPDATES] = TRUE
                }
            } else {
                settingsDataStore.edit { settings ->
                    settings[AUTO_CHECK_FOR_UPDATES] = FALSE
                }
            }
        }
    }

    override val updateChannel =
        settingsDataStore.data.map { preferences ->
            preferences[UPDATE_CHANNEL] ?: GITHUB
        }

    override suspend fun setUpdateChannel(channel: String) {
        withContext(Dispatchers.IO) {
            settingsDataStore.edit { settings ->
                settings[UPDATE_CHANNEL] = channel
            }
        }
    }

    override val playbackSpeed =
        settingsDataStore.data.map { preferences ->
            preferences[PLAYBACK_SPEED] ?: 1.0f
        }

    override fun setPlaybackSpeed(speed: Float) {
        runBlocking {
            settingsDataStore.edit { settings ->
                settings[PLAYBACK_SPEED] = speed
            }
        }
    }

    override val pitch =
        settingsDataStore.data.map { preferences ->
            preferences[PITCH] ?: 0
        }

    override fun setPitch(pitch: Int) {
        runBlocking {
            settingsDataStore.edit { settings ->
                settings[PITCH] = pitch
            }
        }
    }

    override val dataSyncId =
        settingsDataStore.data.map { preferences ->
            preferences[DATA_SYNC_ID] ?: ""
        }

    override suspend fun setDataSyncId(dataSyncId: String) {
        withContext(Dispatchers.IO) {
            settingsDataStore.edit { settings ->
                settings[DATA_SYNC_ID] = dataSyncId
            }
        }
    }

    override val visitorData =
        settingsDataStore.data.map { preferences ->
            preferences[VISITOR_DATA] ?: ""
        }

    override suspend fun setVisitorData(visitorData: String) {
        withContext(Dispatchers.IO) {
            settingsDataStore.edit { settings ->
                settings[VISITOR_DATA] = visitorData
            }
        }
    }

    override suspend fun setAIProvider(provider: String) {
        withContext(Dispatchers.IO) {
            settingsDataStore.edit { settings ->
                settings[stringPreferencesKey("ai_provider")] = provider
            }
        }
    }

    override val aiProvider: Flow<String> =
        settingsDataStore.data.map { preferences ->
            preferences[AI_PROVIDER] ?: AI_PROVIDER_GEMINI
        }

    override suspend fun setAIApiKey(apiKey: String) {
        withContext(Dispatchers.IO) {
            settingsDataStore.edit { settings ->
                settings[AI_API_KEY] = apiKey
            }
        }
    }

    override val aiApiKey: Flow<String> =
        settingsDataStore.data.map { preferences ->
            preferences[AI_API_KEY] ?: ""
        }

    override suspend fun setExaApiKey(apiKey: String) {
        withContext(Dispatchers.IO) {
            settingsDataStore.edit { settings ->
                settings[EXA_API_KEY] = apiKey
            }
        }
    }

    override val exaApiKey: Flow<String> =
        settingsDataStore.data.map { preferences ->
            preferences[EXA_API_KEY] ?: ""
        }

    override suspend fun setAgentInstructions(instructions: String) {
        withContext(Dispatchers.IO) {
            settingsDataStore.edit { settings ->
                settings[AGENT_INSTRUCTIONS] = instructions.trim().take(LONGEST_AGENT_INSTRUCTIONS)
            }
        }
    }

    override val agentInstructions: Flow<String> =
        settingsDataStore.data.map { preferences ->
            preferences[AGENT_INSTRUCTIONS] ?: ""
        }

    override val useAITranslation: Flow<String> =
        settingsDataStore.data.map { preferences ->
            preferences[USE_AI_TRANSLATION] ?: FALSE
        }

    override suspend fun setUseAITranslation(use: Boolean) {
        withContext(Dispatchers.IO) {
            if (use) {
                settingsDataStore.edit { settings ->
                    settings[USE_AI_TRANSLATION] = TRUE
                }
            } else {
                settingsDataStore.edit { settings ->
                    settings[USE_AI_TRANSLATION] = FALSE
                }
            }
        }
    }

    override val customModelId =
        settingsDataStore.data.map { preferences ->
            preferences[CUSTOM_MODEL_ID] ?: ""
        }

    override suspend fun setCustomModelId(modelId: String) {
        withContext(Dispatchers.IO) {
            settingsDataStore.edit { settings ->
                settings[CUSTOM_MODEL_ID] = modelId
            }
        }
    }

    override val customOpenAIBaseUrl: Flow<String> =
        settingsDataStore.data.map { preferences ->
            preferences[CUSTOM_OPENAI_BASE_URL] ?: ""
        }

    override suspend fun setCustomOpenAIBaseUrl(baseUrl: String) {
        withContext(Dispatchers.IO) {
            settingsDataStore.edit { settings ->
                settings[CUSTOM_OPENAI_BASE_URL] = baseUrl
            }
        }
    }

    override val customOpenAIHeaders: Flow<String> =
        settingsDataStore.data.map { preferences ->
            preferences[CUSTOM_OPENAI_HEADERS] ?: ""
        }

    override suspend fun setCustomOpenAIHeaders(headers: String) {
        withContext(Dispatchers.IO) {
            settingsDataStore.edit { settings ->
                settings[CUSTOM_OPENAI_HEADERS] = headers
            }
        }
    }

    override val localPlaylistFilter: Flow<String> =
        settingsDataStore.data.map { preferences ->
            preferences[LOCAL_PLAYLIST_FILTER] ?: LOCAL_PLAYLIST_FILTER_OLDER_FIRST
        }

    override suspend fun setLocalPlaylistFilter(filter: String) {
        withContext(Dispatchers.IO) {
            settingsDataStore.edit { settings ->
                settings[LOCAL_PLAYLIST_FILTER] = filter
            }
        }
    }

    override val killServiceOnExit: Flow<String> =
        settingsDataStore.data.map { preferences ->
            preferences[KILL_SERVICE_ON_EXIT] ?: FALSE
        }

    override suspend fun setKillServiceOnExit(kill: Boolean) {
        withContext(Dispatchers.IO) {
            if (kill) {
                settingsDataStore.edit { settings ->
                    settings[KILL_SERVICE_ON_EXIT] = TRUE
                }
            } else {
                settingsDataStore.edit { settings ->
                    settings[KILL_SERVICE_ON_EXIT] = FALSE
                }
            }
        }
    }

    override val crossfadeEnabled: Flow<String> =
        settingsDataStore.data.map { preferences ->
            preferences[CROSSFADE_ENABLED] ?: FALSE
        }

    override suspend fun setCrossfadeEnabled(enabled: Boolean) {
        withContext(Dispatchers.IO) {
            if (enabled) {
                settingsDataStore.edit { settings ->
                    settings[CROSSFADE_ENABLED] = TRUE
                }
            } else {
                settingsDataStore.edit { settings ->
                    settings[CROSSFADE_ENABLED] = FALSE
                }
            }
        }
    }

    override val crossfadeDuration: Flow<Int> =
        settingsDataStore.data.map { preferences ->
            preferences[CROSSFADE_DURATION] ?: 5000
        }

    override suspend fun setCrossfadeDuration(duration: Int) {
        withContext(Dispatchers.IO) {
            settingsDataStore.edit { settings ->
                settings[CROSSFADE_DURATION] = duration
            }
        }
    }

    override val crossfadeDjMode: Flow<String> =
        settingsDataStore.data.map { preferences ->
            preferences[CROSSFADE_DJ_MODE] ?: TRUE
        }

    override suspend fun setCrossfadeDjMode(enabled: Boolean) {
        withContext(Dispatchers.IO) {
            settingsDataStore.edit { settings ->
                settings[CROSSFADE_DJ_MODE] = if (enabled) TRUE else FALSE
            }
        }
    }

    // Defaults to FALSE: anyone already running crossfade would otherwise find it silently absent
    // on albums after updating.
    override val crossfadeSkipAlbum: Flow<String> =
        settingsDataStore.data.map { preferences ->
            preferences[CROSSFADE_SKIP_ALBUM] ?: FALSE
        }

    override suspend fun setCrossfadeSkipAlbum(enabled: Boolean) {
        withContext(Dispatchers.IO) {
            settingsDataStore.edit { settings ->
                settings[CROSSFADE_SKIP_ALBUM] = if (enabled) TRUE else FALSE
            }
        }
    }

    // Defaults to FALSE: it spends storage and mobile data on the user's behalf.
    override val autoDownloadLikedSongs: Flow<String> =
        settingsDataStore.data.map { preferences ->
            preferences[AUTO_DOWNLOAD_LIKED_SONGS] ?: FALSE
        }

    override suspend fun setAutoDownloadLikedSongs(enabled: Boolean) {
        withContext(Dispatchers.IO) {
            settingsDataStore.edit { settings ->
                settings[AUTO_DOWNLOAD_LIKED_SONGS] = if (enabled) TRUE else FALSE
            }
        }
    }

    // Defaults to FALSE for the same reason as autoDownloadLikedSongs.
    override val smartDownloadsEnabled: Flow<String> =
        settingsDataStore.data.map { preferences ->
            preferences[SMART_DOWNLOADS_ENABLED] ?: FALSE
        }

    override suspend fun setSmartDownloadsEnabled(enabled: Boolean) {
        withContext(Dispatchers.IO) {
            settingsDataStore.edit { settings ->
                settings[SMART_DOWNLOADS_ENABLED] = if (enabled) TRUE else FALSE
            }
        }
    }

    override val smartDownloadsCount: Flow<Int> =
        settingsDataStore.data.map { preferences ->
            preferences[SMART_DOWNLOADS_COUNT] ?: 50
        }

    override suspend fun setSmartDownloadsCount(count: Int) {
        withContext(Dispatchers.IO) {
            settingsDataStore.edit { settings ->
                settings[SMART_DOWNLOADS_COUNT] = count
            }
        }
    }

    override val smartDownloadsLastRun: Flow<Long> =
        settingsDataStore.data.map { preferences ->
            preferences[SMART_DOWNLOADS_LAST_RUN] ?: 0L
        }

    override suspend fun setSmartDownloadsLastRun(time: Long) {
        withContext(Dispatchers.IO) {
            settingsDataStore.edit { settings ->
                settings[SMART_DOWNLOADS_LAST_RUN] = time
            }
        }
    }

    override val youtubeSubtitleLanguage =
        settingsDataStore.data.map { preferences ->
            val languageValue = language.first()
            preferences[YOUTUBE_SUBTITLE_LANGUAGE] ?: if (languageValue.length >= 2) {
                languageValue
                    .substring(0..1)
            } else {
                "en"
            }
        }

    override suspend fun setYoutubeSubtitleLanguage(language: String) {
        withContext(Dispatchers.IO) {
            settingsDataStore.edit { settings ->
                settings[YOUTUBE_SUBTITLE_LANGUAGE] = language
            }
        }
    }

    override val preferredAudioLanguage =
        settingsDataStore.data.map { preferences ->
            preferences[PREFERRED_AUDIO_LANGUAGE] ?: ""
        }

    override suspend fun setPreferredAudioLanguage(language: String) {
        withContext(Dispatchers.IO) {
            settingsDataStore.edit { settings ->
                settings[PREFERRED_AUDIO_LANGUAGE] = language.trim()
            }
        }
    }

    override val helpBuildLyricsDatabase: Flow<String> =
        settingsDataStore.data.map { preferences ->
            preferences[HELP_BUILD_LYRICS_DATABASE] ?: FALSE
        }

    override suspend fun setHelpBuildLyricsDatabase(help: Boolean) {
        withContext(Dispatchers.IO) {
            if (help) {
                settingsDataStore.edit { settings ->
                    settings[HELP_BUILD_LYRICS_DATABASE] = TRUE
                }
            } else {
                settingsDataStore.edit { settings ->
                    settings[HELP_BUILD_LYRICS_DATABASE] = FALSE
                }
            }
        }
    }

    override val contributorName: Flow<String> =
        settingsDataStore.data.map { preferences ->
            preferences[CONTRIBUTOR_NAME] ?: ""
        }

    override val contributorEmail: Flow<String> =
        settingsDataStore.data.map { preferences ->
            preferences[CONTRIBUTOR_EMAIL] ?: ""
        }

    override suspend fun setContributorLyricsDatabase(
        contributor: Pair<String, String>?, // contributor name and email, null if anonymous
    ) {
        withContext(Dispatchers.IO) {
            settingsDataStore.edit { settings ->
                if (contributor == null) {
                    settings[CONTRIBUTOR_NAME] = ""
                    settings[CONTRIBUTOR_EMAIL] = ""
                } else {
                    settings[CONTRIBUTOR_NAME] = contributor.first
                    settings[CONTRIBUTOR_EMAIL] = contributor.second
                }
            }
        }
    }

    override val backupDownloaded: Flow<String> =
        settingsDataStore.data.map { preferences ->
            preferences[BACKUP_DOWNLOADED] ?: FALSE
        }

    override suspend fun setBackupDownloaded(backupDownloaded: Boolean) {
        withContext(Dispatchers.IO) {
            if (backupDownloaded) {
                settingsDataStore.edit { settings ->
                    settings[BACKUP_DOWNLOADED] = TRUE
                }
            } else {
                settingsDataStore.edit { settings ->
                    settings[BACKUP_DOWNLOADED] = FALSE
                }
            }
        }
    }

    // One instance: MiniPlayer collects this on every recomposition, and a new Flow each time
    // restarted its DataStore collector at every progress tick.
    private val _enableLiquidGlass =
        settingsDataStore.data.map { preferences ->
            preferences[LIQUID_GLASS] ?: FALSE
        }

    override val enableLiquidGlass: Flow<String>
        get() = _enableLiquidGlass

    override suspend fun setEnableLiquidGlass(enable: Boolean) {
        withContext(Dispatchers.IO) {
            if (enable) {
                settingsDataStore.edit { settings ->
                    settings[LIQUID_GLASS] = TRUE
                }
            } else {
                settingsDataStore.edit { settings ->
                    settings[LIQUID_GLASS] = FALSE
                }
            }
        }
    }

    override val explicitContentEnabled: Flow<String> =
        settingsDataStore.data.map { preferences ->
            preferences[EXPLICIT_CONTENT_ENABLED] ?: TRUE
        }

    override suspend fun setExplicitContentEnabled(enabled: Boolean) {
        withContext(Dispatchers.IO) {
            if (enabled) {
                settingsDataStore.edit { settings ->
                    settings[EXPLICIT_CONTENT_ENABLED] = TRUE
                }
            } else {
                settingsDataStore.edit { settings ->
                    settings[EXPLICIT_CONTENT_ENABLED] = FALSE
                }
            }
        }
    }

    override val discordToken: Flow<String> =
        settingsDataStore.data.map { preferences ->
            preferences[DISCORD_TOKEN] ?: ""
        }

    override suspend fun setDiscordToken(token: String) {
        withContext(Dispatchers.IO) {
            settingsDataStore.edit { settings ->
                settings[DISCORD_TOKEN] = token
            }
        }
        Logger.i("Auth", if (token.isEmpty()) "Discord: token cleared" else "Discord: token saved")
    }

    override val discordSession: Flow<DiscordSession?> =
        settingsDataStore.data.map { preferences ->
            val accessToken = preferences[DISCORD_ACCESS_TOKEN]
            val refreshToken = preferences[DISCORD_REFRESH_TOKEN]
            if (accessToken.isNullOrEmpty() || refreshToken.isNullOrEmpty()) {
                null
            } else {
                DiscordSession(
                    accessToken = accessToken,
                    refreshToken = refreshToken,
                    expiresAtMs = preferences[DISCORD_TOKEN_EXPIRES_AT] ?: 0L,
                )
            }
        }

    override suspend fun setDiscordSession(session: DiscordSession?) {
        withContext(Dispatchers.IO) {
            settingsDataStore.edit { settings ->
                if (session == null) {
                    settings.remove(DISCORD_ACCESS_TOKEN)
                    settings.remove(DISCORD_REFRESH_TOKEN)
                    settings.remove(DISCORD_TOKEN_EXPIRES_AT)
                } else {
                    settings[DISCORD_ACCESS_TOKEN] = session.accessToken
                    settings[DISCORD_REFRESH_TOKEN] = session.refreshToken
                    settings[DISCORD_TOKEN_EXPIRES_AT] = session.expiresAtMs
                }
            }
        }
        Logger.i("Auth", if (session == null) "Discord: OAuth session cleared" else "Discord: OAuth session saved")
    }

    override val richPresenceEnabled: Flow<String> =
        settingsDataStore.data.map { preferences ->
            preferences[RICH_PRESENCE] ?: FALSE
        }

    override suspend fun setRichPresenceEnabled(enabled: Boolean) {
        withContext(Dispatchers.IO) {
            settingsDataStore.edit { settings ->
                settings[RICH_PRESENCE] = if (enabled) TRUE else FALSE
            }
        }
    }

    override val lastfmSessionKey: Flow<String> =
        settingsDataStore.data.map { preferences ->
            preferences[LASTFM_SESSION_KEY] ?: ""
        }

    override val lastfmUsername: Flow<String> =
        settingsDataStore.data.map { preferences ->
            preferences[LASTFM_USERNAME] ?: ""
        }

    /**
     * Key and username are written together, and an empty key clears both.
     *
     * They only mean anything as a pair: a username with no key cannot scrobble, and a key with no
     * username leaves settings unable to say whose account is connected. One edit also means
     * logging out cannot leave half the pair behind if the process dies mid-way.
     */
    override suspend fun setLastfmSession(
        sessionKey: String,
        username: String,
    ) {
        withContext(Dispatchers.IO) {
            settingsDataStore.edit { settings ->
                settings[LASTFM_SESSION_KEY] = sessionKey
                settings[LASTFM_USERNAME] = if (sessionKey.isEmpty()) "" else username
            }
        }
        Logger.i("Auth", if (sessionKey.isEmpty()) "Last.fm: session cleared" else "Last.fm: session saved")
    }

    override val lastfmScrobbleEnabled: Flow<String> =
        settingsDataStore.data.map { preferences ->
            preferences[LASTFM_SCROBBLE_ENABLED] ?: TRUE
        }

    override suspend fun setLastfmScrobbleEnabled(enabled: Boolean) {
        withContext(Dispatchers.IO) {
            settingsDataStore.edit { settings ->
                settings[LASTFM_SCROBBLE_ENABLED] = if (enabled) TRUE else FALSE
            }
        }
    }

    override val listenBrainzToken: Flow<String> =
        settingsDataStore.data.map { preferences ->
            preferences[LISTENBRAINZ_TOKEN] ?: ""
        }

    override val listenBrainzUsername: Flow<String> =
        settingsDataStore.data.map { preferences ->
            preferences[LISTENBRAINZ_USERNAME] ?: ""
        }

    /** Token and username in one edit, like [setLastfmSession]; the server stays as the user set it. */
    override suspend fun setListenBrainzSession(
        token: String,
        username: String,
        validatedFor: String?,
    ): Boolean {
        var saved = false
        withContext(Dispatchers.IO) {
            settingsDataStore.edit { settings ->
                val storedApi = settings[LISTENBRAINZ_API]?.takeIf { it.isNotEmpty() } ?: LISTENBRAINZ_OFFICIAL_API
                if (validatedFor != null && validatedFor != storedApi) return@edit
                settings[LISTENBRAINZ_TOKEN] = token
                settings[LISTENBRAINZ_USERNAME] = if (token.isEmpty()) "" else username
                saved = true
            }
        }
        if (saved) Logger.i("Auth", if (token.isEmpty()) "ListenBrainz: token cleared" else "ListenBrainz: token saved")
        return saved
    }

    /** A token belongs to one server, so switching servers drops it in the same edit. */
    override suspend fun setListenBrainzApiBase(apiBase: String) {
        withContext(Dispatchers.IO) {
            settingsDataStore.edit { settings ->
                if ((settings[LISTENBRAINZ_API] ?: "") != apiBase) {
                    settings[LISTENBRAINZ_TOKEN] = ""
                    settings[LISTENBRAINZ_USERNAME] = ""
                }
                settings[LISTENBRAINZ_API] = apiBase
            }
        }
        Logger.i("Auth", "ListenBrainz: server changed, token cleared")
    }

    override val listenBrainzApiBase: Flow<String> =
        settingsDataStore.data.map { preferences -> preferences[LISTENBRAINZ_API] ?: "" }

    override val listenBrainzSession: Flow<ListenBrainzSessionData> =
        settingsDataStore.data.map { preferences ->
            ListenBrainzSessionData(
                token = preferences[LISTENBRAINZ_TOKEN] ?: "",
                username = preferences[LISTENBRAINZ_USERNAME] ?: "",
                apiBase = preferences[LISTENBRAINZ_API]?.takeIf { it.isNotEmpty() } ?: LISTENBRAINZ_OFFICIAL_API,
            )
        }

    override suspend fun clearListenBrainzSessionIf(
        token: String,
        apiBase: String,
    ) {
        var cleared = false
        withContext(Dispatchers.IO) {
            settingsDataStore.edit { settings ->
                val storedApi = settings[LISTENBRAINZ_API]?.takeIf { it.isNotEmpty() } ?: LISTENBRAINZ_OFFICIAL_API
                if (settings[LISTENBRAINZ_TOKEN] == token && storedApi == apiBase) {
                    settings[LISTENBRAINZ_TOKEN] = ""
                    settings[LISTENBRAINZ_USERNAME] = ""
                    cleared = true
                }
            }
        }
        if (cleared) Logger.i("Auth", "ListenBrainz: token cleared")
    }

    override val librefmSession: Flow<LibrefmSessionData> =
        settingsDataStore.data.map { preferences ->
            LibrefmSessionData(preferences[LIBREFM_SESSION_KEY] ?: "", preferences[LIBREFM_USERNAME] ?: "")
        }

    override suspend fun setLibrefmSession(
        sessionKey: String,
        username: String,
    ) {
        withContext(Dispatchers.IO) {
            settingsDataStore.edit { settings ->
                settings[LIBREFM_SESSION_KEY] = sessionKey
                settings[LIBREFM_USERNAME] = if (sessionKey.isEmpty()) "" else username
            }
        }
        Logger.i("Auth", if (sessionKey.isEmpty()) "Libre.fm: session cleared" else "Libre.fm: session saved")
    }

    override val librefmScrobbleEnabled: Flow<String> =
        settingsDataStore.data.map { preferences -> preferences[LIBREFM_SCROBBLE_ENABLED] ?: TRUE }

    override suspend fun setLibrefmScrobbleEnabled(enabled: Boolean) {
        withContext(Dispatchers.IO) {
            settingsDataStore.edit { settings -> settings[LIBREFM_SCROBBLE_ENABLED] = if (enabled) TRUE else FALSE }
        }
    }

    override val tealSession: Flow<TealSessionData> =
        settingsDataStore.data.map { preferences ->
            TealSessionData(
                did = preferences[TEAL_DID] ?: "",
                handle = preferences[TEAL_HANDLE] ?: "",
                pdsUrl = preferences[TEAL_PDS] ?: "",
                appPassword = preferences[TEAL_APP_PASSWORD] ?: "",
            )
        }

    override suspend fun setTealSession(session: TealSessionData) {
        val clear = session.did.isEmpty()
        withContext(Dispatchers.IO) {
            settingsDataStore.edit { settings ->
                settings[TEAL_DID] = session.did
                settings[TEAL_HANDLE] = if (clear) "" else session.handle
                settings[TEAL_PDS] = if (clear) "" else session.pdsUrl
                settings[TEAL_APP_PASSWORD] = if (clear) "" else session.appPassword
            }
        }
        Logger.i("Auth", if (clear) "teal.fm: account cleared" else "teal.fm: account saved")
    }

    override val tealScrobbleEnabled: Flow<String> =
        settingsDataStore.data.map { preferences -> preferences[TEAL_SCROBBLE_ENABLED] ?: TRUE }

    override suspend fun setTealScrobbleEnabled(enabled: Boolean) {
        withContext(Dispatchers.IO) {
            settingsDataStore.edit { settings -> settings[TEAL_SCROBBLE_ENABLED] = if (enabled) TRUE else FALSE }
        }
    }

    override val tealStatusEnabled: Flow<String> =
        settingsDataStore.data.map { preferences -> preferences[TEAL_STATUS_ENABLED] ?: FALSE }

    override suspend fun setTealStatusEnabled(enabled: Boolean) {
        withContext(Dispatchers.IO) {
            settingsDataStore.edit { settings -> settings[TEAL_STATUS_ENABLED] = if (enabled) TRUE else FALSE }
        }
    }

    override val listenBrainzScrobbleEnabled: Flow<String> =
        settingsDataStore.data.map { preferences ->
            preferences[LISTENBRAINZ_SCROBBLE_ENABLED] ?: TRUE
        }

    override suspend fun setListenBrainzScrobbleEnabled(enabled: Boolean) {
        withContext(Dispatchers.IO) {
            settingsDataStore.edit { settings ->
                settings[LISTENBRAINZ_SCROBBLE_ENABLED] = if (enabled) TRUE else FALSE
            }
        }
    }

    override val localTrackingEnabled: Flow<String> =
        settingsDataStore.data.map { preferences ->
            preferences[LOCAL_TRACKING_ENABLED] ?: FALSE
        }

    override suspend fun setLocalTrackingEnabled(enabled: Boolean) {
        withContext(Dispatchers.IO) {
            settingsDataStore.edit { settings ->
                settings[LOCAL_TRACKING_ENABLED] = if (enabled) TRUE else FALSE
            }
        }
    }

    override val blogNotificationEnabled: Flow<String> =
        settingsDataStore.data.map { preferences ->
            preferences[BLOG_NOTIFICATION_ENABLED] ?: TRUE
        }

    override suspend fun setBlogNotificationEnabled(enabled: Boolean) {
        withContext(Dispatchers.IO) {
            settingsDataStore.edit { settings ->
                settings[BLOG_NOTIFICATION_ENABLED] = if (enabled) TRUE else FALSE
            }
        }
    }

    // Auto Backup
    override val autoBackupEnabled: Flow<String> =
        settingsDataStore.data.map { preferences ->
            preferences[AUTO_BACKUP_ENABLED] ?: FALSE
        }

    override suspend fun setAutoBackupEnabled(enabled: Boolean) {
        withContext(Dispatchers.IO) {
            settingsDataStore.edit { settings ->
                settings[AUTO_BACKUP_ENABLED] = if (enabled) TRUE else FALSE
            }
        }
    }

    override val autoBackupFrequency: Flow<String> =
        settingsDataStore.data.map { preferences ->
            preferences[AUTO_BACKUP_FREQUENCY] ?: DataStoreManager.AUTO_BACKUP_FREQUENCY_DAILY
        }

    override suspend fun setAutoBackupFrequency(frequency: String) {
        withContext(Dispatchers.IO) {
            settingsDataStore.edit { settings ->
                settings[AUTO_BACKUP_FREQUENCY] = frequency
            }
        }
    }

    override val autoBackupMaxFiles: Flow<Int> =
        settingsDataStore.data.map { preferences ->
            preferences[AUTO_BACKUP_MAX_FILES] ?: 5
        }

    override suspend fun setAutoBackupMaxFiles(max: Int) {
        withContext(Dispatchers.IO) {
            settingsDataStore.edit { settings ->
                settings[AUTO_BACKUP_MAX_FILES] = max
            }
        }
    }

    override val autoBackupLastTime: Flow<Long> =
        settingsDataStore.data.map { preferences ->
            preferences[AUTO_BACKUP_LAST_TIME] ?: 0L
        }

    override suspend fun setAutoBackupLastTime(time: Long) {
        withContext(Dispatchers.IO) {
            settingsDataStore.edit { settings ->
                settings[AUTO_BACKUP_LAST_TIME] = time
            }
        }
    }

    companion object Settings {
        val APP_VERSION = stringPreferencesKey("app_version")
        val COOKIE = stringPreferencesKey("cookie")

        val PAGE_ID = stringPreferencesKey("page_id")
        val AUTH_USER = intPreferencesKey("auth_user")
        val LOGGED_IN = stringPreferencesKey("logged_in")
        val LOCATION = stringPreferencesKey("location")
        val MOOD_AND_GENRES_CACHE = stringPreferencesKey("mood_and_genres_cache")
        val MOOD_ARTWORK_CACHE = stringPreferencesKey("mood_artwork_cache")
        val TASTE_PROFILE = stringPreferencesKey("ai_taste_profile")
        val QUALITY = stringPreferencesKey("quality")
        val DOWNLOAD_QUALITY = stringPreferencesKey("download_quality")
        val VIDEO_DOWNLOAD_QUALITY = stringPreferencesKey("video_download_quality")
        val NORMALIZE_VOLUME = stringPreferencesKey("normalize_volume")
        val SKIP_SILENT = stringPreferencesKey("skip_silent")
        val SAVE_STATE_OF_PLAYBACK = stringPreferencesKey("save_state_of_playback")
        val SAVE_RECENT_SONG = stringPreferencesKey("save_recent_song")
        val RECENT_SONG_MEDIA_ID_KEY = stringPreferencesKey("recent_song_media_id")
        val RECENT_SONG_POSITION_KEY = stringPreferencesKey("recent_song_position")
        val RECENT_ROW_ID_KEY = longPreferencesKey("recent_row_id")
        val SHUFFLE_KEY = stringPreferencesKey("shuffle_key")
        val REPEAT_KEY = stringPreferencesKey("repeat_key")
        val SEND_BACK_TO_GOOGLE = stringPreferencesKey("send_back_to_google")
        val FROM_SAVED_PLAYLIST = stringPreferencesKey("from_saved_playlist")

        val KILL_SERVICE_ON_EXIT = stringPreferencesKey("kill_service_on_exit")
        val CROSSFADE_ENABLED = stringPreferencesKey("crossfade_enabled")
        val CROSSFADE_DURATION = intPreferencesKey("crossfade_duration")
        val CROSSFADE_DJ_MODE = stringPreferencesKey("crossfade_dj_mode")
        val CROSSFADE_SKIP_ALBUM = stringPreferencesKey("crossfade_skip_album")
        val AUTO_DOWNLOAD_LIKED_SONGS = stringPreferencesKey("auto_download_liked_songs")
        val SMART_DOWNLOADS_ENABLED = stringPreferencesKey("smart_downloads_enabled")
        val SMART_DOWNLOADS_COUNT = intPreferencesKey("smart_downloads_count")
        val SMART_DOWNLOADS_LAST_RUN = longPreferencesKey("smart_downloads_last_run")
        val LYRICS_PROVIDER = stringPreferencesKey("lyrics_provider")
        val LYRICS_SOURCES = stringPreferencesKey("lyrics_sources")
        val LYRICS_PREFER_WORD_SYNC = stringPreferencesKey("lyrics_prefer_word_sync")
        val LYRICS_YOUTUBE_TRANSCRIPT_FOR_VIDEOS = stringPreferencesKey("lyrics_youtube_transcript_for_videos")
        val LYRICS_YOUTUBE_AUTO_CAPTIONS = stringPreferencesKey("lyrics_youtube_auto_captions")
        val TRANSLATION_LANGUAGE = stringPreferencesKey("translation_language")
        val USE_TRANSLATION_LANGUAGE = stringPreferencesKey("use_translation_language")

        val SPONSOR_BLOCK_ENABLED = stringPreferencesKey("sponsor_block_enabled")
        val MAX_SONG_CACHE_SIZE = intPreferencesKey("maxSongCacheSize")
        val WATCH_VIDEO_INSTEAD_OF_PLAYING_AUDIO =
            stringPreferencesKey("watch_video_instead_of_playing_audio")
        val RADIO_AUDIO_ONLY = stringPreferencesKey("radio_audio_only")
        val SKIP_AI_ARTISTS = stringPreferencesKey("skip_ai_artists")
        val SKIP_DISLIKED_SONGS = stringPreferencesKey("skip_disliked_songs")
        val PAUSE_WHEN_MUTED = stringPreferencesKey("pause_when_muted")
        val RESUME_LONG_TRACKS = stringPreferencesKey("resume_long_tracks")
        val VIDEO_QUALITY = stringPreferencesKey("video_quality")
        val PLAYER_VOLUME = floatPreferencesKey("player_volume")
        val SPDC = stringPreferencesKey("sp_dc")
        val SPOTIFY_LYRICS = stringPreferencesKey("spotify_lyrics")
        val SYNC_FOLLOW_TO_YOUTUBE = stringPreferencesKey("sync_follow_to_youtube")
        val EQUALIZER_AUTOEQ_PROFILE = stringPreferencesKey("equalizer_autoeq_profile")
        val EQUALIZER_BANDS = stringPreferencesKey("equalizer_bands")
        val EQUALIZER_ENABLED = stringPreferencesKey("equalizer_enabled")
        val EQUALIZER_TYPE = stringPreferencesKey("equalizer_type")
        val EQUALIZER_PREAMP = stringPreferencesKey("equalizer_preamp")
        val EQUALIZER_PER_OUTPUT = stringPreferencesKey("equalizer_per_output")
        val DELAY_ENABLED = stringPreferencesKey("delay_enabled")
        val DELAY_TIME_MS = stringPreferencesKey("delay_time_ms")
        val DELAY_FEEDBACK = stringPreferencesKey("delay_feedback")
        val DELAY_MIX = stringPreferencesKey("delay_mix")
        val REVERB_ENABLED = stringPreferencesKey("reverb_enabled")
        val EIGHT_D_ENABLED = stringPreferencesKey("eight_d_enabled")
        val EIGHT_D_DIRECTION = stringPreferencesKey("eight_d_direction")
        val EIGHT_D_PERIOD_SECONDS = stringPreferencesKey("eight_d_period_seconds")
        val REVERB_PRESET = stringPreferencesKey("reverb_preset")
        val REVERB_MIX = stringPreferencesKey("reverb_mix")
        val MODULATION_ENABLED = stringPreferencesKey("modulation_enabled")
        val MODULATION_TYPE = stringPreferencesKey("modulation_type")
        val MODULATION_SPEED_HZ = stringPreferencesKey("modulation_speed_hz")
        val MODULATION_DEPTH = stringPreferencesKey("modulation_depth")
        val MODULATION_MIX = stringPreferencesKey("modulation_mix")
        val DISTORTION_ENABLED = stringPreferencesKey("distortion_enabled")
        val DISTORTION_AMOUNT = stringPreferencesKey("distortion_amount")
        val CROSSFEED_ENABLED = stringPreferencesKey("crossfeed_enabled")
        val CROSSFEED_LEVEL = stringPreferencesKey("crossfeed_level")
        val NIGHT_MODE_ENABLED = stringPreferencesKey("night_mode_enabled")
        val NIGHT_MODE_LEVEL = stringPreferencesKey("night_mode_level")
        val OUTPUT_MIX_ENABLED = stringPreferencesKey("output_mix_enabled")
        val OUTPUT_MONO = stringPreferencesKey("output_mono")
        val OUTPUT_BALANCE = stringPreferencesKey("output_balance")
        val SPOTIFY_CANVAS = stringPreferencesKey("spotify_canvas")
        val AM_ANIMATED_ARTWORK = stringPreferencesKey("am_animated_artwork")
        val SPOTIFY_CLIENT_TOKEN = stringPreferencesKey("spotify_client_token")
        val SPOTIFY_CLIENT_TOKEN_EXPIRES = longPreferencesKey("spotify_client_token_expires")
        val SPOTIFY_PERSONAL_TOKEN = stringPreferencesKey("spotify_personal_token")
        val SPOTIFY_PERSONAL_TOKEN_EXPIRES = longPreferencesKey("spotify_personal_token_expires")
        val TIDAL_CLIENT_ID = stringPreferencesKey("tidal_client_id")
        val TIDAL_CLIENT_SECRET = stringPreferencesKey("tidal_client_secret")
        val HOME_LIMIT = intPreferencesKey("home_limit")
        val CHART_KEY = stringPreferencesKey("chart_key")
        val THEME_MODE = stringPreferencesKey("theme_mode")
        val THEME_COLOR_SOURCE = stringPreferencesKey("theme_color_source")
        val CUSTOM_THEME_COLOR = stringPreferencesKey("custom_theme_color")
        val NOW_PLAYING_STYLE = stringPreferencesKey("now_playing_style")
        val LYRICS_STYLE = stringPreferencesKey("lyrics_style")
        val ROMANIZATION_LANGUAGES = stringPreferencesKey("romanization_languages")
        val LYRICS_OFFSET_MS = intPreferencesKey("lyrics_offset_ms")
        val USING_PROXY = stringPreferencesKey("using_proxy")
        val PROXY_TYPE = stringPreferencesKey("proxy_type")
        val PROXY_HOST = stringPreferencesKey("proxy_host")
        val PROXY_PORT = intPreferencesKey("proxy_port")
        val PROXY_USERNAME = stringPreferencesKey("proxy_username")
        val PROXY_PASSWORD = stringPreferencesKey("proxy_password")
        val ENDLESS_QUEUE = stringPreferencesKey("endless_queue")
        val KEEP_YOUTUBE_PLAYLIST_OFFLINE = stringPreferencesKey("keep_youtube_playlist_offline")
        val COMBINE_LOCAL_AND_YOUTUBE_LIKED = stringPreferencesKey("combine_local_and_youtube_liked")
        val SHOULD_SHOW_LOG_IN_REQUIRED_ALERT = stringPreferencesKey("should_show_log_in_required_alert")
        val AUTO_CHECK_FOR_UPDATES = stringPreferencesKey("auto_check_for_updates")
        val UPDATE_CHANNEL = stringPreferencesKey("update_channel")
        val PLAYBACK_SPEED = floatPreferencesKey("playback_speed")
        val PITCH = intPreferencesKey("pitch")
        val OPEN_APP_TIME = intPreferencesKey("open_app_time")
        val DATA_SYNC_ID = stringPreferencesKey("data_sync_id")
        val VISITOR_DATA = stringPreferencesKey("visitor_data")
        val AI_PROVIDER = stringPreferencesKey("ai_provider")
        val AI_API_KEY = stringPreferencesKey("ai_gemini_api_key")
        val EXA_API_KEY = stringPreferencesKey("exa_api_key")
        val AGENT_INSTRUCTIONS = stringPreferencesKey("agent_instructions")

        val CUSTOM_MODEL_ID = stringPreferencesKey("custom_model_id")
        val CUSTOM_OPENAI_BASE_URL = stringPreferencesKey("custom_openai_base_url")
        val CUSTOM_OPENAI_HEADERS = stringPreferencesKey("custom_openai_headers")

        val USE_AI_TRANSLATION = stringPreferencesKey("use_ai_translation")

        val LOCAL_PLAYLIST_FILTER = stringPreferencesKey("local_playlist_filter")
        val YOUTUBE_SUBTITLE_LANGUAGE = stringPreferencesKey("youtube_subtitle_language")
        val PREFERRED_AUDIO_LANGUAGE = stringPreferencesKey("preferred_audio_language")
        val HELP_BUILD_LYRICS_DATABASE = stringPreferencesKey("help_build_lyrics_database")
        val CONTRIBUTOR_NAME = stringPreferencesKey("contributor_name")
        val CONTRIBUTOR_EMAIL = stringPreferencesKey("contributor_email")

        val BACKUP_DOWNLOADED = stringPreferencesKey("backup_downloaded")

        val LIQUID_GLASS = stringPreferencesKey("liquid_glass")

        val EXPLICIT_CONTENT_ENABLED = stringPreferencesKey("explicit_content_enabled")

        val DISCORD_TOKEN = stringPreferencesKey("discord_token")
        val DISCORD_ACCESS_TOKEN = stringPreferencesKey("discord_access_token")
        val DISCORD_REFRESH_TOKEN = stringPreferencesKey("discord_refresh_token")
        val DISCORD_TOKEN_EXPIRES_AT = longPreferencesKey("discord_token_expires_at")
        val RICH_PRESENCE = stringPreferencesKey("rich_presence")

        val LASTFM_SESSION_KEY = stringPreferencesKey("lastfm_session_key")
        val LASTFM_USERNAME = stringPreferencesKey("lastfm_username")
        val LASTFM_SCROBBLE_ENABLED = stringPreferencesKey("lastfm_scrobble_enabled")

        val LISTENBRAINZ_TOKEN = stringPreferencesKey("listenbrainz_token")
        val LISTENBRAINZ_USERNAME = stringPreferencesKey("listenbrainz_username")
        val LISTENBRAINZ_SCROBBLE_ENABLED = stringPreferencesKey("listenbrainz_scrobble_enabled")
        val LISTENBRAINZ_API = stringPreferencesKey("listenbrainz_api")

        /** Same value as org.simpmusic.listenbrainz.OFFICIAL_API_BASE; data does not see that module's constants here. */
        const val LISTENBRAINZ_OFFICIAL_API = "https://api.listenbrainz.org/1/"
        val LIBREFM_SESSION_KEY = stringPreferencesKey("librefm_session")
        val LIBREFM_USERNAME = stringPreferencesKey("librefm_username")
        val LIBREFM_SCROBBLE_ENABLED = stringPreferencesKey("librefm_scrobble_enabled")
        val TEAL_DID = stringPreferencesKey("teal_did")
        val TEAL_HANDLE = stringPreferencesKey("teal_handle")
        val TEAL_PDS = stringPreferencesKey("teal_pds")
        val TEAL_APP_PASSWORD = stringPreferencesKey("teal_app_password")
        val TEAL_SCROBBLE_ENABLED = stringPreferencesKey("teal_scrobble_enabled")
        val TEAL_STATUS_ENABLED = stringPreferencesKey("teal_status_enabled")

        val LOCAL_TRACKING_ENABLED = stringPreferencesKey("local_tracking_enabled")

        val BLOG_NOTIFICATION_ENABLED = stringPreferencesKey("blog_notification_enabled")

        // Auto Backup
        val AUTO_BACKUP_ENABLED = stringPreferencesKey("auto_backup_enabled")
        val AUTO_BACKUP_FREQUENCY = stringPreferencesKey("auto_backup_frequency")
        val AUTO_BACKUP_MAX_FILES = intPreferencesKey("auto_backup_max_files")
        val AUTO_BACKUP_LAST_TIME = longPreferencesKey("auto_backup_last_time")
    }
}

expect fun createDataStoreInstance(): DataStore<Preferences>

/**
 * A preferences file of its own beside the settings file, for state that belongs to this install
 * only: backups copy the settings file, never these. [name] is the file name without
 * `.preferences_pb`. DataStore allows one instance per file, so each name is created once, by a
 * Koin single.
 */
expect fun createLocalDataStore(name: String): DataStore<Preferences>
