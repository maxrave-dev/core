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

package com.maxrave.domain.manager

import com.maxrave.domain.data.model.discord.DiscordSession
import com.maxrave.domain.data.model.lyrics.LyricsSourceSetting
import com.maxrave.domain.data.model.network.ProxyConfiguration
import com.maxrave.domain.data.player.CrossfeedLevel
import com.maxrave.domain.data.player.EightDDirection
import com.maxrave.domain.data.player.EqualizerSettings
import com.maxrave.domain.data.player.ModulationType
import com.maxrave.domain.data.player.NightLevel
import com.maxrave.domain.data.player.ReverbPreset
import kotlinx.coroutines.flow.Flow

interface DataStoreManager {
    val appVersion: Flow<String>

    suspend fun setAppVersion(version: String)

    val openAppTime: Flow<Int>

    suspend fun openApp()

    suspend fun resetOpenAppTime()

    suspend fun doneOpenAppTime()

    val location: Flow<String>

    suspend fun setLocation(location: String)

    val quality: Flow<String>

    suspend fun setQuality(quality: String)

    val downloadQuality: Flow<String>

    suspend fun setDownloadQuality(quality: String)

    val videoDownloadQuality: Flow<String>

    suspend fun setVideoDownloadQuality(quality: String)

    val language: Flow<String>

    /**
     * Serialized "Moods & Genres" browse result, so the search and home screens can paint their
     * category grid immediately instead of waiting on the network every time. Null until the
     * first successful fetch.
     */
    val moodAndGenresCache: Flow<String?>

    suspend fun setMoodAndGenresCache(json: String)

    /**
     * Cover art resolved per browse category, keyed by its params. The category list itself
     * carries no artwork, so each cover costs one full category browse — worth remembering on
     * disk rather than paying again every time the search screen opens.
     */
    val moodArtworkCache: Flow<String?>

    suspend fun setMoodArtworkCache(json: String)

    /**
     * The AI's reading of the listener's taste behind the Library card, as serialized JSON. Null
     * until the first reading, and set back to null when the listening history is cleared.
     */
    val tasteProfile: Flow<String?>

    suspend fun setTasteProfile(json: String?)

    fun getString(key: String): Flow<String?>

    suspend fun putString(
        key: String,
        value: String,
    )

    val loggedIn: Flow<String>
    val cookie: Flow<String>
    val pageId: Flow<String>
    val authUser: Flow<Int>

    suspend fun setCookie(
        cookie: String,
        pageId: String?,
        authUser: Int = 0,
    )

    suspend fun setLoggedIn(logged: Boolean)

    val normalizeVolume: Flow<String>

    suspend fun setNormalizeVolume(normalize: Boolean)

    val skipSilent: Flow<String>

    suspend fun setSkipSilent(skip: Boolean)

    val saveStateOfPlayback: Flow<String>

    suspend fun setSaveStateOfPlayback(save: Boolean)

    val shuffleKey: Flow<String>
    val repeatKey: Flow<String>

    suspend fun recoverShuffleAndRepeatKey(
        shuffle: Boolean,
        repeat: Int,
    )

    val saveRecentSongAndQueue: Flow<String>

    suspend fun setSaveRecentSongAndQueue(save: Boolean)

    val recentMediaId: Flow<String>
    val recentPosition: Flow<String>
    val recentRowId: Flow<Long>

    suspend fun saveRecentSong(
        mediaId: String,
        position: Long,
        rowId: Long,
    )

    val playlistFromSaved: Flow<String>

    suspend fun setPlaylistFromSaved(playlist: String)

    val sendBackToGoogle: Flow<String>

    suspend fun setSendBackToGoogle(send: Boolean)

    val sponsorBlockEnabled: Flow<String>

    suspend fun setSponsorBlockEnabled(enabled: Boolean)

    suspend fun getSponsorBlockCategories(): ArrayList<String>

    suspend fun setSponsorBlockCategories(categories: ArrayList<String>)

    val enableTranslateLyric: Flow<String>

    suspend fun setEnableTranslateLyric(enable: Boolean)

    /** Every lyrics source in the order the user wants them asked. Emits only when the list changes. */
    val lyricsSources: Flow<List<LyricsSourceSetting>>

    suspend fun setLyricsSources(sources: List<LyricsSourceSetting>)

    /** Keep asking further sources when one has lyrics without word times. */
    val preferWordSyncedLyrics: Flow<Boolean>

    suspend fun setPreferWordSyncedLyrics(prefer: Boolean)

    /** For a video, YouTube's own transcript first, even with the YouTube source off; the list only when it has none. */
    val youtubeTranscriptForVideos: Flow<Boolean>

    suspend fun setYoutubeTranscriptForVideos(on: Boolean)

    /** Whether YouTube captions may be ones YouTube generated itself; written ones still come first. */
    val youtubeAutoCaptions: Flow<Boolean>

    suspend fun setYoutubeAutoCaptions(on: Boolean)

    val translationLanguage: Flow<String>

    suspend fun setTranslationLanguage(language: String)

    val maxSongCacheSize: Flow<Int>

    suspend fun setMaxSongCacheSize(size: Int)

    val watchVideoInsteadOfPlayingAudio: Flow<String>

    suspend fun setWatchVideoInsteadOfPlayingAudio(watch: Boolean)

    /**
     * Whether a radio queue should carry audio only, dropping the video entries YouTube mixes in.
     *
     * Scoped to radios on purpose — it is not a global "hide every video" switch, so a playlist or
     * an album the user picked themselves still plays exactly what it contains.
     */
    val radioAudioOnly: Flow<String>

    suspend fun setRadioAudioOnly(audioOnly: Boolean)

    /**
     * Whether radios and the queue Endless queue extends skip songs by channels on AiSList.
     * Scoped like [radioAudioOnly]: a playlist or album the user picked plays what it contains.
     */
    val skipAiArtists: Flow<String>

    suspend fun setSkipAiArtists(skip: Boolean)

    /** Move on when a song disliked on YouTube comes up by itself. Off by default. */
    val skipDislikedSongs: Flow<Boolean>

    suspend fun setSkipDislikedSongs(skip: Boolean)

    /** Pause at volume zero, and play again when the volume comes back. Off by default. */
    val pauseWhenMuted: Flow<Boolean>

    suspend fun setPauseWhenMuted(pause: Boolean)

    /** Start podcasts and long tracks where they stopped. On by default. */
    val resumeLongTracks: Flow<Boolean>

    suspend fun setResumeLongTracks(resume: Boolean)

    val playerVolume: Flow<Float>

    suspend fun setPlayerVolume(volume: Float)

    val videoQuality: Flow<String>

    suspend fun setVideoQuality(quality: String)

    val spdc: Flow<String>

    suspend fun setSpdc(spdc: String)

    /**
     * Whether following an artist in the app also subscribes to their YouTube channel.
     *
     * Off by default and only settable while signed in: Follow has always been local-only, and
     * writing to someone's account is not something to start doing without being asked.
     */
    /**
     * Ten equalizer band gains in dB, comma separated, or empty for flat.
     *
     * Stored as text rather than ten keys because the bands are only ever read and written
     * together — a curve is one setting, not ten.
     */
    /**
     * Whether the equalizer is applied at all.
     *
     * Separate from the curve so switching it off keeps the shape the user built — turning it back
     * on returns to their settings rather than to flat.
     */
    val equalizerEnabled: Flow<String>

    suspend fun setEqualizerEnabled(enabled: Boolean)

    /**
     * The curve, its preamp and the AutoEq profile last imported, read and written in one piece: the
     * moment between a boosted curve and the headroom it needs is a moment that clips.
     */
    val equalizerCurve: Flow<EqualizerSettings>

    suspend fun setEqualizerCurve(curve: EqualizerSettings)

    /**
     * One of [EQUALIZER_TYPE_BUILT_IN], [EQUALIZER_TYPE_SYSTEM]. Android only — Desktop has no system
     * equalizer and always runs the built-in one. The two never run together.
     */
    val equalizerType: Flow<String>

    suspend fun setEqualizerType(type: String)

    /** The AutoEq profile last imported, as [EqualizerSettings.autoEqProfile] writes it, or empty. */
    val equalizerAutoEqProfile: Flow<String>

    /** Whether each output keeps an equalizer curve of its own. Off by default: one curve for all. */
    val equalizerPerOutput: Flow<Boolean>

    suspend fun setEqualizerPerOutput(enabled: Boolean)

    /**
     * Whether the echo is applied at all.
     *
     * Separate from the three values below for the same reason the equalizer switch is separate
     * from its curve: switching it off has to take the filter out of the audio chain, but the
     * numbers the user dialled in stay put, so switching it back on returns to their echo rather
     * than to the default one.
     */
    val delayEnabled: Flow<String>

    suspend fun setDelayEnabled(enabled: Boolean)

    /** Spacing between echo repeats in milliseconds — where the taps land, not how many there are. */
    val delayTimeMs: Flow<Int>

    suspend fun setDelayTimeMs(timeMs: Int)

    /**
     * How much of each repeat survives into the next one, 0..0.9.
     *
     * The number of audible taps is derived from this rather than stored beside it: a tail length
     * and a tap count are two ways of saying the same thing, and storing both creates a pair that
     * can disagree.
     */
    val delayFeedback: Flow<Float>

    suspend fun setDelayFeedback(feedback: Float)

    /** Echo level against the dry signal, 0..1. */
    val delayMix: Flow<Float>

    suspend fun setDelayMix(mix: Float)

    /**
     * Whether the reverb is applied at all. Separate from the room and the mix on the same
     * reasoning as [delayEnabled] — the room the user picked outlives the switch.
     */
    val reverbEnabled: Flow<String>

    suspend fun setReverbEnabled(enabled: Boolean)

    /**
     * The room being convolved against, as the raw [ReverbPreset] name.
     *
     * Stored as the name and handed back unresolved because a name survives the list growing —
     * an index is a position, and inserting a room in the middle of the list would silently move
     * every device onto a different one. Readers resolve it themselves and fall back to the
     * default when the stored name comes from a newer build than the one reading it.
     */
    val reverbPreset: Flow<String>

    suspend fun setReverbPreset(preset: ReverbPreset)

    /** Wet level of the reverb against the dry signal, 0..1. */
    val reverbMix: Flow<Float>

    suspend fun setReverbMix(mix: Float)

    val eightDEnabled: Flow<String>

    suspend fun setEightDEnabled(enabled: Boolean)

    val eightDDirection: Flow<String>

    suspend fun setEightDDirection(direction: EightDDirection)

    /** Seconds per full revolution, 3..30 in 0.5-second increments. */
    val eightDPeriodSeconds: Flow<Float>

    suspend fun setEightDPeriodSeconds(seconds: Float)

    /** Chorus or flanger, with the values kept while it is off, as for every effect here. */
    val modulationEnabled: Flow<Boolean>

    suspend fun setModulationEnabled(enabled: Boolean)

    val modulationType: Flow<ModulationType>

    suspend fun setModulationType(type: ModulationType)

    /** Sweeps per second. */
    val modulationSpeedHz: Flow<Float>

    suspend fun setModulationSpeedHz(speedHz: Float)

    /** How far the sweep reaches, 0..1. */
    val modulationDepth: Flow<Float>

    suspend fun setModulationDepth(depth: Float)

    /** Level of the swept copy against the dry signal, 0..1. */
    val modulationMix: Flow<Float>

    suspend fun setModulationMix(mix: Float)

    val distortionEnabled: Flow<Boolean>

    suspend fun setDistortionEnabled(enabled: Boolean)

    /** 0..1 */
    val distortionAmount: Flow<Float>

    suspend fun setDistortionAmount(amount: Float)

    val crossfeedEnabled: Flow<Boolean>

    suspend fun setCrossfeedEnabled(enabled: Boolean)

    val crossfeedLevel: Flow<CrossfeedLevel>

    suspend fun setCrossfeedLevel(level: CrossfeedLevel)

    val nightModeEnabled: Flow<Boolean>

    suspend fun setNightModeEnabled(enabled: Boolean)

    val nightModeLevel: Flow<NightLevel>

    suspend fun setNightModeLevel(level: NightLevel)

    /** Mono and balance share one switch. */
    val outputMixEnabled: Flow<Boolean>

    suspend fun setOutputMixEnabled(enabled: Boolean)

    val outputMono: Flow<Boolean>

    suspend fun setOutputMono(mono: Boolean)

    /** -1 left .. 1 right. */
    val outputBalance: Flow<Float>

    suspend fun setOutputBalance(balance: Float)

    val syncFollowToYouTube: Flow<String>

    suspend fun setSyncFollowToYouTube(enabled: Boolean)

    val spotifyLyrics: Flow<String>

    suspend fun setSpotifyLyrics(spotifyLyrics: Boolean)

    val spotifyCanvas: Flow<String>

    suspend fun setSpotifyCanvas(spotifyCanvas: Boolean)

    /**
     * Animated album artwork from the hidden AM catalog, used in place of a Spotify canvas. It
     * needs no account of any kind, so unlike [spotifyCanvas] it is never gated on a login.
     */
    val amAnimatedArtwork: Flow<String>

    suspend fun setAMAnimatedArtwork(enabled: Boolean)

    val spotifyClientToken: Flow<String>

    suspend fun setSpotifyClientToken(token: String)

    val spotifyClientTokenExpires: Flow<Long>

    suspend fun setSpotifyClientTokenExpires(expires: Long)

    val tidalClientId: Flow<String>

    suspend fun setTidalClientId(value: String)

    val tidalClientSecret: Flow<String>

    suspend fun setTidalClientSecret(value: String)

    val spotifyPersonalToken: Flow<String>

    suspend fun setSpotifyPersonalToken(token: String)

    val spotifyPersonalTokenExpires: Flow<Long>

    suspend fun setSpotifyPersonalTokenExpires(expires: Long)

    val homeLimit: Flow<Int>

    suspend fun setHomeLimit(limit: Int)

    val chartKey: Flow<String>

    suspend fun setChartKey(key: String)

    val usingProxy: Flow<String>

    suspend fun setUsingProxy(usingProxy: Boolean)

    val proxyType: Flow<ProxyType>

    suspend fun setProxyType(proxyType: ProxyType)

    val proxyHost: Flow<String>

    suspend fun setProxyHost(proxyHost: String)

    val proxyPort: Flow<Int>

    suspend fun setProxyPort(proxyPort: Int)

    val proxyUsername: Flow<String>

    suspend fun setProxyUsername(proxyUsername: String)

    val proxyPassword: Flow<String>

    suspend fun setProxyPassword(proxyPassword: String)

    fun getJVMProxy(): ProxyConfiguration?

    val endlessQueue: Flow<String>

    suspend fun setEndlessQueue(endlessQueue: Boolean)

    val keepYouTubePlaylistOffline: Flow<String>

    suspend fun setKeepYouTubePlaylistOffline(keep: Boolean)

    val combineLocalAndYouTubeLiked: Flow<String>

    suspend fun setCombineLocalAndYouTubeLiked(combine: Boolean)

    val shouldShowLogInRequiredAlert: Flow<String>

    suspend fun setShouldShowLogInRequiredAlert(shouldShow: Boolean)

    val autoCheckForUpdates: Flow<String>

    suspend fun setAutoCheckForUpdates(autoCheck: Boolean)

    val updateChannel: Flow<String>

    suspend fun setUpdateChannel(channel: String)

    val playbackSpeed: Flow<Float>

    fun setPlaybackSpeed(speed: Float)

    val pitch: Flow<Int>

    fun setPitch(pitch: Int)

    val dataSyncId: Flow<String>

    suspend fun setDataSyncId(dataSyncId: String)

    val visitorData: Flow<String>

    suspend fun setVisitorData(visitorData: String)

    suspend fun setAIProvider(provider: String)

    val aiProvider: Flow<String>

    suspend fun setAIApiKey(apiKey: String)

    val aiApiKey: Flow<String>

    /** The user's own key for exa.ai, with which the agent searches the web. Empty without one. */
    suspend fun setExaApiKey(apiKey: String)

    val exaApiKey: Flow<String>

    /** What the user wants of the agent in every chat, in their own words. At most [LONGEST_AGENT_INSTRUCTIONS] characters. */
    suspend fun setAgentInstructions(instructions: String)

    val agentInstructions: Flow<String>

    val useAITranslation: Flow<String>

    suspend fun setUseAITranslation(use: Boolean)

    val customModelId: Flow<String>

    suspend fun setCustomModelId(modelId: String)

    val customOpenAIBaseUrl: Flow<String>

    suspend fun setCustomOpenAIBaseUrl(baseUrl: String)

    val customOpenAIHeaders: Flow<String>

    suspend fun setCustomOpenAIHeaders(headers: String)

    val localPlaylistFilter: Flow<String>

    suspend fun setLocalPlaylistFilter(filter: String)

    val killServiceOnExit: Flow<String>

    suspend fun setKillServiceOnExit(kill: Boolean)

    val crossfadeEnabled: Flow<String>

    suspend fun setCrossfadeEnabled(enabled: Boolean)

    val crossfadeDuration: Flow<Int>

    suspend fun setCrossfadeDuration(duration: Int)

    val crossfadeDjMode: Flow<String>

    suspend fun setCrossfadeDjMode(enabled: Boolean)

    /**
     * When on, transitions *between tracks of the same album* skip the crossfade, so an album that
     * was sequenced to run continuously keeps doing so. Edges still crossfade: the last album track
     * into whatever follows it fades normally. Off by default — it changes how crossfade behaves
     * for anyone already using it.
     */
    val crossfadeSkipAlbum: Flow<String>

    suspend fun setCrossfadeSkipAlbum(enabled: Boolean)

    /**
     * When on, liking a song also queues it for offline download, at the existing download quality.
     *
     * Off by default — it spends storage and data without the user asking each time. Only applies
     * from the moment it is switched on: songs liked earlier are left alone, and unliking never
     * removes a download that already exists.
     */
    val autoDownloadLikedSongs: Flow<String>

    suspend fun setAutoDownloadLikedSongs(enabled: Boolean)

    /**
     * Smart downloads (Android only) keep the songs played most, scored from local tracking,
     * downloaded, and refresh them at most once a day when the app opens on an unmetered network.
     * Off by default, for the same reason as [autoDownloadLikedSongs].
     */
    val smartDownloadsEnabled: Flow<String>

    suspend fun setSmartDownloadsEnabled(enabled: Boolean)

    /** How many songs Smart downloads keep: 25, 50 or 100. */
    val smartDownloadsCount: Flow<Int>

    suspend fun setSmartDownloadsCount(count: Int)

    /** When Smart downloads last ran, in epoch milliseconds. 0 lets the next app open run them at once. */
    val smartDownloadsLastRun: Flow<Long>

    suspend fun setSmartDownloadsLastRun(time: Long)

    val youtubeSubtitleLanguage: Flow<String>

    suspend fun setYoutubeSubtitleLanguage(language: String)

    /**
     * Language code (e.g. "vi") of the audio track to prefer on videos that ship several — dubbed
     * podcasts, mostly. Empty means the original track. Deliberately NOT defaulted to the app
     * language the way [youtubeSubtitleLanguage] is: that would swap the speaker's own voice for an
     * AI dub for every user whose app language has one.
     */
    val preferredAudioLanguage: Flow<String>

    suspend fun setPreferredAudioLanguage(language: String)

    val helpBuildLyricsDatabase: Flow<String>

    suspend fun setHelpBuildLyricsDatabase(help: Boolean)

    val contributorName: Flow<String>
    val contributorEmail: Flow<String>

    suspend fun setContributorLyricsDatabase(contributor: Pair<String, String>?)

    val backupDownloaded: Flow<String>

    suspend fun setBackupDownloaded(backupDownloaded: Boolean)

    val enableLiquidGlass: Flow<String>

    suspend fun setEnableLiquidGlass(enable: Boolean)

    /** One of [THEME_MODE_SYSTEM], [THEME_MODE_DARK], [THEME_MODE_LIGHT], [THEME_MODE_AMOLED]. */
    val themeMode: Flow<String>

    suspend fun setThemeMode(mode: String)

    /** One of [THEME_COLOR_DEFAULT], [THEME_COLOR_WALLPAPER], [THEME_COLOR_CUSTOM]. */
    val themeColorSource: Flow<String>

    suspend fun setThemeColorSource(source: String)

    /** Seed color for the custom theme as an 8-digit ARGB hex string (e.g. "FF8ECAE6"). */
    val customThemeColor: Flow<String>

    suspend fun setCustomThemeColor(argbHex: String)

    /** One of [NOW_PLAYING_STYLE_SPOTIFY], [NOW_PLAYING_STYLE_M3_EXPRESSIVE], [NOW_PLAYING_STYLE_APPLE_MUSIC], [NOW_PLAYING_STYLE_SOUNDCLOUD]. */
    val nowPlayingStyle: Flow<String>

    suspend fun setNowPlayingStyle(style: String)

    /**
     * One of [LYRICS_STYLE_CLASSIC], [LYRICS_STYLE_APPLE_MUSIC]. Deliberately independent of
     * [nowPlayingStyle]: it governs how a lyric line is drawn, everywhere lyrics are drawn —
     * the fullscreen sheet included, whichever player style is in use.
     */
    val lyricsStyle: Flow<String>

    suspend fun setLyricsStyle(style: String)

    /**
     * Which languages get a Latin-script reading shown for their lyrics, as a comma-separated list
     * of [org.simpmusic.lyrics.romanization.RomanizationLanguage] NAMES — empty string means the
     * feature is off, which is the default.
     *
     * Stored as names rather than ordinals because an enum's ordinal is a position, not an
     * identity: inserting a language into the middle of that enum would silently repoint every
     * saved preference. Stored as ONE key rather than twelve booleans so reading it is a single
     * flow rather than a combine of twelve.
     */
    val romanizationLanguages: Flow<String>

    suspend fun setRomanizationLanguages(languages: String)

    /**
     * How far the audio a listener actually HEARS lags the player's own position, in milliseconds.
     * Bluetooth is the reason this exists: the sink buffers, so at player position P the ear is
     * hearing P - offset, and every lyric display was lighting its line that much too early.
     *
     * Applied at READ time — a display picks its line from `position - offset` — so nothing is
     * written back into the cached [com.maxrave.domain.data.model.metadata.Line] rows, the
     * community lyrics database never sees a local correction, and a change lands on the next
     * frame instead of the next track.
     *
     * Signed and deliberately unbounded: positive pushes lyrics later (the Bluetooth case),
     * negative pulls them earlier, and how far is the listener's call. 0 by default.
     */
    val lyricsOffsetMs: Flow<Int>

    suspend fun setLyricsOffsetMs(offsetMs: Int)

    val explicitContentEnabled: Flow<String>

    suspend fun setExplicitContentEnabled(enabled: Boolean)

    val discordToken: Flow<String>

    suspend fun setDiscordToken(token: String)

    /** The OAuth login used by Full builds; null when logged out. */
    val discordSession: Flow<DiscordSession?>

    suspend fun setDiscordSession(session: DiscordSession?)

    val richPresenceEnabled: Flow<String>

    suspend fun setRichPresenceEnabled(enabled: Boolean)

    /** Last.fm session key. Has no expiry — it stays valid until the user revokes it on last.fm. */
    val lastfmSessionKey: Flow<String>

    /** The logged-in Last.fm username, kept only so settings can show whose account is connected. */
    val lastfmUsername: Flow<String>

    suspend fun setLastfmSession(
        sessionKey: String,
        username: String,
    )

    val lastfmScrobbleEnabled: Flow<String>

    suspend fun setLastfmScrobbleEnabled(enabled: Boolean)

    /** ListenBrainz user token, pasted from listenbrainz.org/settings. Valid until the user resets it there. */
    val listenBrainzToken: Flow<String>

    /** The ListenBrainz username the token belongs to, kept only so settings can show it. */
    val listenBrainzUsername: Flow<String>

    /**
     * Saves token and username in one edit; an empty token clears both. The server is kept. With
     * [validatedFor] set, saves only while that is still the stored server (a token checked against
     * one server must never be sent to another); returns whether it saved.
     */
    suspend fun setListenBrainzSession(
        token: String,
        username: String,
        validatedFor: String? = null,
    ): Boolean

    /** Sets the server (empty for listenbrainz.org); a different one clears the token in the same edit. */
    suspend fun setListenBrainzApiBase(apiBase: String)

    /** The API base of a self-hosted ListenBrainz-compatible server, empty for listenbrainz.org. */
    val listenBrainzApiBase: Flow<String>

    /** Token, username and API base read from one snapshot, so a send never pairs a token with another server. */
    val listenBrainzSession: Flow<ListenBrainzSessionData>

    /** Clears the session only if it is still the one [token] and [apiBase] belong to. */
    suspend fun clearListenBrainzSessionIf(
        token: String,
        apiBase: String,
    )

    /** Libre.fm session key from auth.getSession, and the account it belongs to. */
    val librefmSession: Flow<LibrefmSessionData>

    suspend fun setLibrefmSession(
        sessionKey: String,
        username: String,
    )

    val librefmScrobbleEnabled: Flow<String>

    suspend fun setLibrefmScrobbleEnabled(enabled: Boolean)

    /** The teal.fm account, read in one snapshot. Null fields until the user logs in. */
    val tealSession: Flow<TealSessionData>

    /** Saves the whole account in one edit; an empty [did] clears it. */
    suspend fun setTealSession(session: TealSessionData)

    val tealScrobbleEnabled: Flow<String>

    suspend fun setTealScrobbleEnabled(enabled: Boolean)

    /** Whether "Show what you're playing" writes fm.teal.actor.status. */
    val tealStatusEnabled: Flow<String>

    suspend fun setTealStatusEnabled(enabled: Boolean)

    val listenBrainzScrobbleEnabled: Flow<String>

    suspend fun setListenBrainzScrobbleEnabled(enabled: Boolean)

    val localTrackingEnabled: Flow<String>

    suspend fun setLocalTrackingEnabled(enabled: Boolean)

    val blogNotificationEnabled: Flow<String>

    suspend fun setBlogNotificationEnabled(enabled: Boolean)

    // Auto Backup
    val autoBackupEnabled: Flow<String>

    suspend fun setAutoBackupEnabled(enabled: Boolean)

    val autoBackupFrequency: Flow<String>

    suspend fun setAutoBackupFrequency(frequency: String)

    val autoBackupMaxFiles: Flow<Int>

    suspend fun setAutoBackupMaxFiles(max: Int)

    val autoBackupLastTime: Flow<Long>

    suspend fun setAutoBackupLastTime(time: Long)

    enum class ProxyType {
        PROXY_TYPE_HTTP,
        PROXY_TYPE_SOCKS,
    }

    companion object Values {
        const val SIMPMUSIC = "simpmusic"

        const val FDROID = "fdroid"
        const val GITHUB_FOSS_NIGHTLY = "github_foss_nightly"
        const val GITHUB = "github_release"

        const val REPEAT_MODE_OFF = "REPEAT_MODE_OFF"
        const val REPEAT_ONE = "REPEAT_ONE"
        const val REPEAT_ALL = "REPEAT_ALL"

        const val TRUE = "TRUE"
        const val FALSE = "FALSE"

        /** The CID of the teal.fm status this device wrote (getString/putString; empty when none). */
        const val TEAL_STATUS_CID = "teal_status_cid"

        /** A teal.fm status delete that failed: "<did> <cid>" (getString/putString; empty when none). */
        const val TEAL_PENDING_DELETE = "teal_pending_delete"
        const val THEME_MODE_SYSTEM = "SYSTEM"
        const val THEME_MODE_DARK = "DARK"
        const val THEME_MODE_LIGHT = "LIGHT"

        /** Dark with a pure black page and surface, for OLED screens. */
        const val THEME_MODE_AMOLED = "AMOLED"

        const val THEME_COLOR_DEFAULT = "DEFAULT"
        const val THEME_COLOR_WALLPAPER = "WALLPAPER"
        const val THEME_COLOR_CUSTOM = "CUSTOM"

        const val DEFAULT_THEME_COLOR_HEX = "FF8ECAE6"

        const val NOW_PLAYING_STYLE_SPOTIFY = "SPOTIFY"
        const val NOW_PLAYING_STYLE_M3_EXPRESSIVE = "M3_EXPRESSIVE"
        const val NOW_PLAYING_STYLE_APPLE_MUSIC = "APPLE_MUSIC"
        const val NOW_PLAYING_STYLE_SOUNDCLOUD = "SOUNDCLOUD"

        const val LYRICS_STYLE_CLASSIC = "CLASSIC"
        const val LYRICS_STYLE_APPLE_MUSIC = "APPLE_MUSIC"

        const val EQUALIZER_TYPE_BUILT_IN = "BUILT_IN"
        const val EQUALIZER_TYPE_SYSTEM = "SYSTEM"

        const val CROSSFADE_DURATION_AUTO = 0

        const val PROXY_TYPE_HTTP = "http"
        const val PROXY_TYPE_SOCKS = "socks"

        // AI
        const val AI_PROVIDER_GEMINI = "gemini"
        const val AI_PROVIDER_OPENAI = "openai"
        const val AI_PROVIDER_CUSTOM_OPENAI = "custom_openai"

        /** Kilo's gateway: lyrics translation works with no key, and it has a default model. */
        const val AI_PROVIDER_KILO = "kilo"

        /** They are sent with every request, on the user's own key. */
        const val LONGEST_AGENT_INSTRUCTIONS = 1_500

        /** Kilo's own router over its free models, the one model that needs no account. */
        const val AI_KILO_MODEL = "kilo-auto/free"

        /** The model of Apple Intelligence, on the device ([OnDeviceAi]). It is offered only where there is one. */
        const val AI_PROVIDER_APPLE = "apple"

        /**
         * OpenAI-compatible providers the AI client has a preset base URL for, as stored setting →
         * provider name. None but [AI_PROVIDER_KILO] and [AI_PROVIDER_APPLE] has a default model, so Settings asks for a model ID.
         */
        val AI_PROVIDER_PRESETS: Map<String, String> =
            linkedMapOf(
                "openrouter" to "OpenRouter",
                "groq" to "Groq",
                "deepseek" to "DeepSeek",
                "mistral" to "Mistral AI",
                "xai" to "xAI (Grok)",
                "together" to "Together AI",
                "fireworks" to "Fireworks AI",
                "cerebras" to "Cerebras",
                "anthropic" to "Anthropic",
                AI_PROVIDER_KILO to "Kilo (free, no API key)",
                AI_PROVIDER_APPLE to "Apple Intelligence (free, on this device)",
            )

        const val LOCAL_PLAYLIST_FILTER_OLDER_FIRST = "older_first"
        const val LOCAL_PLAYLIST_FILTER_NEWER_FIRST = "newer_first"
        const val LOCAL_PLAYLIST_FILTER_TITLE = "title"
        const val LOCAL_PLAYLIST_FILTER_CUSTOM_ORDER = "custom_order"

        // Auto Backup Frequency
        const val AUTO_BACKUP_FREQUENCY_DAILY = "daily"
        const val AUTO_BACKUP_FREQUENCY_WEEKLY = "weekly"
        const val AUTO_BACKUP_FREQUENCY_MONTHLY = "monthly"
    }
}

data class ListenBrainzSessionData(
    val token: String,
    val username: String,
    /** Normalized API base, listenbrainz.org's own when none was set. */
    val apiBase: String,
)

data class LibrefmSessionData(
    val sessionKey: String,
    val username: String,
)

data class TealSessionData(
    val did: String = "",
    val handle: String = "",
    val pdsUrl: String = "",
    val appPassword: String = "",
)
