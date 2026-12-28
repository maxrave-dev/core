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

@file:Suppress("ktlint:standard:class-naming")

package com.maxrave.common

import com.maxrave.logger.Logger
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.LocalTime
import kotlinx.datetime.Month

object Config {
    /**
     * Anything else is our APK renamed and re-signed by someone. The last one is the vivo build
     * (vivoAndroidApp): vivo's Origin Island only follows packages on vivo's own list.
     */
    val OFFICIAL_PACKAGE_NAMES =
        setOf(
            "com.maxrave.simpmusic",
            "com.maxrave.simpmusic.dev",
            "com.spotify.music",
        )

    const val SPOTIFY_LOG_IN_URL: String = "https://accounts.spotify.com/en/login"
    const val SPOTIFY_ACCOUNT_URL = "https://accounts.spotify.com/en/status"
    const val YOUTUBE_MUSIC_MAIN_URL = "https://music.youtube.com/"
    const val LOG_IN_URL =
        "https://accounts.google.com/ServiceLogin?ltmpl=music&service=youtube&uilel=3&passive=true&continue=https%3A%2F%2Fwww.youtube.com%2Fsignin%3Faction_handle_signin%3Dtrue%26app%3Ddesktop%26hl%3Den%26next%3Dhttps%253A%252F%252Fmusic.youtube.com%252F%26feature%3D__FEATURE__&hl=en"

    const val SONG_CLICK = "SONG_CLICK"
    const val VIDEO_CLICK = "VIDEO_CLICK"
    const val PLAYLIST_CLICK = "PLAYLIST_CLICK"
    const val ALBUM_CLICK = "ALBUM_CLICK"
    const val RADIO_CLICK = "RADIO_CLICK"
    const val MINIPLAYER_CLICK = "MINIPLAYER_CLICK"
    const val SHARE = "SHARE"
    const val RECOVER_TRACK_QUEUE = "RECOVER_TRACK_QUEUE"

    const val PLAYER_CACHE = "playerCache"
    const val DOWNLOAD_CACHE = "downloadCache"
    const val CANVAS_CACHE = "canvasCache"
    const val SERVICE_SCOPE = "serviceScope"
    const val MAIN_PLAYER = "mainPlayer"
    const val SECONDARY_PLAYER = "secondaryPlayer"

    val REMOVED_SONG_DATE_TIME: LocalDateTime = LocalDateTime(LocalDate(2003, Month.AUGUST, 26), LocalTime(3, 0))
}

/*** Update supported location from sigma67/ytmusicapi
 *
 */
object SUPPORTED_LOCATION {
    val items: Array<CharSequence> =
        arrayOf(
            "AE",
            "AR",
            "AT",
            "AU",
            "AZ",
            "BA",
            "BD",
            "BE",
            "BG",
            "BH",
            "BO",
            "BR",
            "BY",
            "CA",
            "CH",
            "CL",
            "CO",
            "CR",
            "CY",
            "CZ",
            "DE",
            "DK",
            "DO",
            "DZ",
            "EC",
            "EE",
            "EG",
            "ES",
            "FI",
            "FR",
            "GB",
            "GE",
            "GH",
            "GR",
            "GT",
            "HK",
            "HN",
            "HR",
            "HU",
            "ID",
            "IE",
            "IL",
            "IN",
            "IQ",
            "IS",
            "IT",
            "JM",
            "JO",
            "JP",
            "KE",
            "KH",
            "KR",
            "KW",
            "KZ",
            "LA",
            "LB",
            "LI",
            "LK",
            "LT",
            "LU",
            "LV",
            "LY",
            "MA",
            "ME",
            "MK",
            "MT",
            "MX",
            "MY",
            "NG",
            "NI",
            "NL",
            "NO",
            "NP",
            "NZ",
            "OM",
            "PA",
            "PE",
            "PG",
            "PH",
            "PK",
            "PL",
            "PR",
            "PT",
            "PY",
            "QA",
            "RO",
            "RS",
            "RU",
            "SA",
            "SE",
            "SG",
            "SI",
            "SK",
            "SN",
            "SV",
            "TH",
            "TN",
            "TR",
            "TW",
            "TZ",
            "UA",
            "UG",
            "US",
            "UY",
            "VE",
            "VN",
            "YE",
            "ZA",
            "ZW",
        )
}

object SUPPORTED_LANGUAGE {
    val items: Array<CharSequence> =
        arrayOf(
            "English",
            "Tiếng Việt",
            "Italiano",
            "Deutsch",
            "Русский",
            "Türkçe",
            "Suomi",
            "Polski",
            "Português",
            "Français",
            "Español",
            "简体中文 (Simplified Chinese)",
            "Bahasa Indonesia",
            "اللغة العربية",
            "日本語",
            "繁體中文 (Traditional Chinese)",
            "Українська",
            "עברית",
            "Azerbaijani",
            "हिन्दी",
            "ภาษาไทย",
            "Nederlands",
            "한국어",
            "Català",
            "فارسی",
            "български",
            "Svenska",
            "Hrvatski",
        )
    val codes: Array<String> =
        arrayOf(
            "en-US",
            "vi-VN",
            "it-IT",
            "de-DE",
            "ru-RU",
            "tr-TR",
            "fi-FI",
            "pl-PL",
            "pt-PT",
            "fr-FR",
            "es-ES",
            "zh-CN",
            "id-ID",
            "ar-SA",
            "ja-JP",
            "zh-Hant-TW",
            "uk-UA",
            "iw-IL",
            "az-AZ",
            "hi-IN",
            "th-TH",
            "nl-NL",
            "ko-KR",
            "ca-ES",
            "fa-AF",
            "bg-BG",
            "sv-SE",
            "hr-HR",
        )

    fun getLanguageFromCode(code: String?): String {
        val index =
            codes.indexOf(
                if (code == "he-IL") {
                    "iw-IL"
                } else {
                    code
                },
            )
        Logger.d("Config", "getLanguageFromCode: $code")
        Logger.w("Config", "getLanguageFromCode: ${items.getOrNull(index)}")
        if (index == -1) {
            return "English"
        }
        return (items.getOrNull(index) ?: "English").toString()
    }

    fun getCodeFromLanguage(language: String?): String {
        val index = items.indexOf(language ?: "English")
        Logger.d("Config", "getCodeFromLanguage: $index")
        if (index == -1) {
            return "en-US"
        }
        Logger.w("Config", "getCodeFromLanguage: ${codes.getOrNull(index)}")
        return (codes.getOrNull(index) ?: "en-US")
    }
}

/**
 * The YouTube stream format ids (`itag`) SimpMusic asks for, in one place.
 *
 * YouTube publishes dozens; these are the handful the player, the downloader and the extractor
 * health-check all have to agree on. Every itag reference belongs here — a bare number inside a
 * `find { it.itag == ... }` reads as an arbitrary constant, and the next person cannot tell that it
 * is the same stream the quality setting three modules away is supposed to produce.
 */
object ITAG {
    /** Opus, adaptive audio — what the "Low" audio-quality setting selects. */
    const val AUDIO_OPUS_LOW: Int = 250

    /** Opus, adaptive audio — what the "Medium" audio-quality setting selects. */
    const val AUDIO_OPUS_MEDIUM: Int = 251

    /** Opus 256 kbps, adaptive audio — the "High" setting. YouTube serves it to Premium accounts only. */
    const val AUDIO_OPUS_HIGH: Int = 774

    /**
     * AAC 256 kbps, adaptive audio — the AAC twin of [AUDIO_OPUS_HIGH]. An account entitled to
     * high-quality audio is given one family or the other, so this is the fallback when 774 is absent.
     */
    const val AUDIO_AAC_HIGH: Int = 141

    /** H.264 360p, adaptive video — what the "360p" video-quality setting selects. */
    const val VIDEO_360P: Int = 134

    /** H.264 720p, adaptive video — what the "720p" video-quality setting selects. */
    const val VIDEO_720P: Int = 136

    /** H.264 1080p, adaptive video — what the "1080p" video-quality setting selects. */
    const val VIDEO_1080P: Int = 137

    /** H.264 360p and AAC muxed into ONE progressive stream, for the single-URL (muxed) path. */
    const val MUXED_360P: Int = 18

    /** Every adaptive audio itag the app knows how to play. */
    val AUDIO: Set<Int> = setOf(AUDIO_OPUS_LOW, AUDIO_OPUS_MEDIUM, AUDIO_OPUS_HIGH, AUDIO_AAC_HIGH)

    /** Every adaptive video itag the app knows how to play. */
    val VIDEO: Set<Int> = setOf(VIDEO_1080P, VIDEO_720P, VIDEO_360P)

    /**
     * The other 256 kbps rendition of the same audio, or null for an itag that has no twin.
     *
     * YouTube hands a high-quality account ONE of the two families, so the one the user picked can
     * simply be absent from a response that still carries its counterpart. Asking for the twin is
     * therefore a better fallback than dropping to "any audio stream", which would silently serve
     * a 70 kbps one instead.
     */
    fun highQualityTwinOf(itag: Int?): Int? =
        when (itag) {
            AUDIO_OPUS_HIGH -> AUDIO_AAC_HIGH
            AUDIO_AAC_HIGH -> AUDIO_OPUS_HIGH
            else -> null
        }

    /** HE-AAC ~48 kbps, adaptive audio: the AAC step for "Low" where only AAC can be decoded (iOS). */
    const val AUDIO_AAC_LOW: Int = 139

    /** AAC-LC ~128 kbps, adaptive audio: the AAC step for "Medium" where only AAC can be decoded (iOS). */
    const val AUDIO_AAC_MEDIUM: Int = 140

    /**
     * The AAC rendition of the step an audio itag stands for, for a player that decodes AAC only
     * (AVFoundation). Not part of [AUDIO]: Android and Desktop never ask for these.
     */
    fun aacStepOf(itag: Int): Int =
        when (itag) {
            AUDIO_OPUS_LOW, AUDIO_AAC_LOW -> AUDIO_AAC_LOW
            AUDIO_OPUS_MEDIUM, AUDIO_AAC_MEDIUM -> AUDIO_AAC_MEDIUM
            else -> AUDIO_AAC_HIGH
        }

    /** The nominal rate of an AAC step from [aacStepOf], in kbps. */
    fun aacKbpsOf(itag: Int): Int =
        when (aacStepOf(itag)) {
            AUDIO_AAC_LOW -> 48
            AUDIO_AAC_MEDIUM -> 128
            else -> 256
        }
}

object QUALITY {
    val items: Array<CharSequence> =
        arrayOf(
            "Low - 66kps",
            "Medium - 129kps",
            "High Opus - 256kps (YT Premium)",
            "High AAC - 256kps (YT Premium)",
        )

    /** Parallel to [items]: an index into one is an index into the other, so the order is load-bearing. */
    val itags: Array<Int> =
        arrayOf(
            ITAG.AUDIO_OPUS_LOW,
            ITAG.AUDIO_OPUS_MEDIUM,
            ITAG.AUDIO_OPUS_HIGH,
            ITAG.AUDIO_AAC_HIGH,
        )

    /**
     * Labels written by older builds, mapped to the item that replaced them.
     *
     * The setting is persisted as the label STRING, not as an index, so renaming an entry orphans
     * every device that already stored the old text. Without this map such a device falls through
     * to [items]`[0]` — silently dropping a Premium account from 256 kbps to 66 kbps.
     */
    private val LEGACY_ITEMS: Map<String, String> =
        mapOf(
            // Split into the Opus and AAC families; the plain "High" was always the Opus one.
            "High - 256kps (YT Premium)" to items[2].toString(),
        )

    /**
     * The stored label as a currently-valid one: itself when still valid, its replacement when it
     * is a known older label, and [items]`[0]` for anything unrecognised.
     *
     * Migration is lazy on purpose — nothing rewrites the stored value, so a read never races a
     * write. The stored text is replaced the next time the user picks an entry themselves.
     */
    fun normalize(saved: String?): String {
        val label = saved ?: return items[0].toString()
        if (items.any { it.toString() == label }) return label
        return LEGACY_ITEMS[label] ?: items[0].toString()
    }

    /** The itag a stored label selects. Goes through [normalize], so older labels still resolve. */
    fun itagOf(saved: String?): Int = itags[items.indexOfFirst { it.toString() == normalize(saved) }]
}

object VIDEO_QUALITY {
    val items: Array<CharSequence> = arrayOf("1080p", "720p", "360p")

    /** Parallel to [items]: an index into one is an index into the other, so the order is load-bearing. */
    val itags: Array<Int> = arrayOf(ITAG.VIDEO_1080P, ITAG.VIDEO_720P, ITAG.VIDEO_360P)
}

object LIMIT_CACHE_SIZE {
    val items: Array<CharSequence> = arrayOf("100MB", "250MB", "500MB", "1GB", "2GB", "5GB", "8GB", "16GB", "32GB", "∞")
    val data: Array<Int> = arrayOf(100, 250, 500, 1000, 2000, 5000, 8000, 16000, 32000, -1)

    fun getDataFromItem(item: CharSequence?): Int {
        val index = items.indexOf(item)
        return data.getOrNull(index) ?: -1
    }

    fun getItemFromData(input: Int?): CharSequence {
        val index = data.indexOf(input)
        return items.getOrNull(index) ?: "∞"
    }
}

// A SponsorBlock segment shorter than this is not skipped. Two reasons, and the second is the
// load-bearing one: the interruption of a seek costs more than the segment itself, and a segment
// shorter than the player's own seek error skips FOREVER - the seek lands short, back inside the
// segment, which immediately re-triggers it. Observed on a real 0.37s segment.
const val SPONSOR_BLOCK_MIN_SEGMENT_SECONDS = 1.0

// Land past the end of a segment rather than exactly on it, for the same reason: a keyframe seek
// may land short, and `current in firstPart..secondPart` is a closed range, so landing exactly on
// the end still counts as being inside it.
const val SPONSOR_BLOCK_SKIP_MARGIN_MS = 500L

sealed class SponsorBlockType(
    val value: String,
) {
    data object SPONSOR : SponsorBlockType("sponsor")

    data object SELF_PROMOTION : SponsorBlockType("selfpromo")

    data object INTERACTION : SponsorBlockType("interaction")

    data object INTRO : SponsorBlockType("intro")

    data object OUTRO : SponsorBlockType("outro")

    data object PREVIEW : SponsorBlockType("preview")

    data object MUSIC_OFF_TOPIC : SponsorBlockType("music_offtopic")

    data object POI_HIGHLIGHT : SponsorBlockType("poi_highlight")

    data object FILLER : SponsorBlockType("filler")

    companion object {
        fun fromValue(value: String): SponsorBlockType? =
            when (value) {
                SPONSOR.value -> SPONSOR
                SELF_PROMOTION.value -> SELF_PROMOTION
                INTERACTION.value -> INTERACTION
                INTRO.value -> INTRO
                OUTRO.value -> OUTRO
                PREVIEW.value -> PREVIEW
                MUSIC_OFF_TOPIC.value -> MUSIC_OFF_TOPIC
                POI_HIGHLIGHT.value -> POI_HIGHLIGHT
                FILLER.value -> FILLER
                else -> null
            }

        fun toList(): List<SponsorBlockType> =
            listOf(
                SPONSOR,
                SELF_PROMOTION,
                INTERACTION,
                INTRO,
                OUTRO,
                PREVIEW,
                MUSIC_OFF_TOPIC,
                POI_HIGHLIGHT,
                FILLER,
            )
    }
}
// object SPONSOR_BLOCK {
//    val list: Array<CharSequence> =
//        arrayOf("sponsor", "selfpromo", "interaction", "intro", "outro", "preview", "music_offtopic", "poi_highlight", "filler")
//    val listName: Array<Int> =
//        arrayOf(
//            R.string.sponsor,
//            R.string.self_promotion,
//            R.string.interaction,
//            R.string.intro,
//            R.string.outro,
//            R.string.preview,
//            R.string.music_off_topic,
//            R.string.poi_highlight,
//            R.string.filler,
//        )
//
//    fun fromDbToName(
//        context: Context,
//        list: List<CharSequence>,
//    ): List<String> {
//        val result = mutableListOf<String>()
//        for (item in list) {
//            val index = list.indexOf(item)
//            result.add(context.getString(listName[index]))
//        }
//        return result
//    }
//
//    fun fromNameToDb(
//        context: Context,
//        input: List<String>,
//    ): List<CharSequence> {
//        val allString = fromDbToName(context, list.toList())
//        val listIndex =
//            allString.map {
//                allString.indexOf(it)
//            }
//        val result =
//            listIndex.mapNotNull {
//                list.getOrNull(it)
//            }
//        return result
//    }
// }

object CHART_SUPPORTED_COUNTRY {
    val items =
        arrayOf(
            "US",
            "ZZ",
            "AR",
            "AU",
            "AT",
            "BE",
            "BO",
            "BR",
            "CA",
            "CL",
            "CO",
            "CR",
            "CZ",
            "DK",
            "DO",
            "EC",
            "EG",
            "SV",
            "EE",
            "FI",
            "FR",
            "DE",
            "GT",
            "HN",
            "HK",
            "HU",
            "IS",
            "IN",
            "ID",
            "IE",
            "IL",
            "IT",
            "JP",
            "KE",
            "LU",
            "MY",
            "MX",
            "NL",
            "NZ",
            "NI",
            "NG",
            "NO",
            "PA",
            "PY",
            "PE",
            "PH",
            "PL",
            "PT",
            "RO",
            "RU",
            "SA",
            "RS",
            "SG",
            "ZA",
            "KR",
            "ES",
            "SE",
            "CH",
            "TW",
            "TZ",
            "TH",
            "TR",
            "UG",
            "UA",
            "AE",
            "GB",
            "UY",
            "VN",
            "ZW",
        )
    val itemsData =
        arrayOf(
            "United States",
            "Global",
            "Argentina",
            "Australia",
            "Austria",
            "Belgium",
            "Bolivia",
            "Brazil",
            "Canada",
            "Chile",
            "Colombia",
            "Costa Rica",
            "Czech Republic",
            "Denmark",
            "Dominican Republic",
            "Ecuador",
            "Egypt",
            "El Salvador",
            "Estonia",
            "Finland",
            "France",
            "Germany",
            "Guatemala",
            "Honduras",
            "Hong Kong",
            "Hungary",
            "Iceland",
            "India",
            "Indonesia",
            "Ireland",
            "Israel",
            "Italy",
            "Japan",
            "Kenya",
            "Luxembourg",
            "Malaysia",
            "Mexico",
            "Netherlands",
            "New Zealand",
            "Nicaragua",
            "Nigeria",
            "Norway",
            "Panama",
            "Paraguay",
            "Peru",
            "Philippines",
            "Poland",
            "Portugal",
            "Romania",
            "Russia",
            "Saudi Arabia",
            "Serbia",
            "Singapore",
            "South Africa",
            "South Korea",
            "Spain",
            "Sweden",
            "Switzerland",
            "Taiwan",
            "Tanzania",
            "Thailand",
            "Turkey",
            "Uganda",
            "Ukraine",
            "United Arab Emirates",
            "United Kingdom",
            "Uruguay",
            "Vietnam",
            "Zimbabwe",
        )
}

object MEDIA_CUSTOM_COMMAND {
    const val LIKE = "like"
    const val REPEAT = "repeat"
    const val RADIO = "radio"
    const val SHUFFLE = "shuffle"

    // Android Auto (Car App Library): asks the session for its platform token
    const val GET_PLATFORM_TOKEN = "get_platform_token"
    const val KEY_PLATFORM_TOKEN = "platform_token"

    // Android Auto: adds the playing song to the Quick-add playlist; the reply carries KEY_MESSAGE
    const val QUICK_ADD = "quick_add"
    const val KEY_MESSAGE = "message"
}

object MEDIA_NOTIFICATION {
    const val NOTIFICATION_ID = 200
    const val NOTIFICATION_CHANNEL_NAME = "SimpMusic Playback Notification"
    const val NOTIFICATION_CHANNEL_ID = "simpmusic_playback_channel_v2"
    const val LEGACY_NOTIFICATION_CHANNEL_ID = "SimpMusic Playback Notification ID"
}

const val SETTINGS_FILENAME = "settings"

const val DOWNLOAD_EXOPLAYER_FOLDER = "download"

const val DB_NAME = "Music Database"

const val EXOPLAYER_DB_NAME = "exoplayer_internal.db"

const val FIRST_TIME_MIGRATION = "first_time_migration"
const val SELECTED_LANGUAGE = "selected_language"

const val STATUS_DONE = "status_done"

const val RESTORE_SUCCESSFUL = "restore_successful"

const val LOCAL_PLAYLIST_ID_SAVED_QUEUE = "LOCAL_PLAYLIST_ID_SAVED_QUEUE"
const val LOCAL_PLAYLIST_ID_DOWNLOADED = "LOCAL_PLAYLIST_ID_DOWNLOADED"
const val LOCAL_PLAYLIST_ID_LIKED = "LOCAL_PLAYLIST_ID_LIKED"
const val LOCAL_PLAYLIST_ID = "LOCAL_PLAYLIST_ID"
const val ASC = "ASC"
const val DESC = "DESC"
const val CUSTOM_ORDER = "CUSTOM_ORDER"
const val TITLE = "TITLE"

object MERGING_DATA_TYPE {
    const val SONG = "Song"
    const val VIDEO = "Video"
}

enum class LibraryChipType {
    YOUR_LIBRARY,
    WRAPPED,
    CHART,
    YOUTUBE_MUSIC_PLAYLIST,
    YOUTUBE_MIX_FOR_YOU,
    LOCAL_PLAYLIST,
    FAVORITE_PLAYLIST,
    DOWNLOADED_PLAYLIST,
    FAVORITE_PODCAST,
    ;

    fun toStringValue(): String =
        when (this) {
            YOUR_LIBRARY -> "your_library"
            YOUTUBE_MUSIC_PLAYLIST -> "youtube_music_playlist"
            YOUTUBE_MIX_FOR_YOU -> "youtube_mix_for_you"
            LOCAL_PLAYLIST -> "local_playlist"
            FAVORITE_PLAYLIST -> "favorite_playlist"
            DOWNLOADED_PLAYLIST -> "downloaded_playlist"
            FAVORITE_PODCAST -> "favorite_podcast"
            CHART -> "chart"
            WRAPPED -> "wrapped"
        }

    companion object {
        fun fromStringValue(value: String): LibraryChipType? =
            when (value) {
                "your_library" -> YOUR_LIBRARY
                "youtube_music_playlist" -> YOUTUBE_MUSIC_PLAYLIST
                "youtube_mix_for_you" -> YOUTUBE_MIX_FOR_YOU
                "local_playlist" -> LOCAL_PLAYLIST
                "favorite_playlist" -> FAVORITE_PLAYLIST
                "downloaded_playlist" -> DOWNLOADED_PLAYLIST
                "favorite_podcast" -> FAVORITE_PODCAST
                "chart" -> CHART
                "wrapped" -> WRAPPED
                else -> null
            }
    }
}