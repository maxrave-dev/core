package com.maxrave.media3.service.callback

import java.util.Locale

internal data class VoiceSearchRequest(
    val rawQuery: String?,
    val mediaFocus: String? = null,
    val title: String? = null,
    val artist: String? = null,
    val album: String? = null,
    val playlist: String? = null,
)

internal sealed interface VoiceSearchPlan {
    /** Empty/unstructured request ("Play music on SimpMusic"): resume or play default library tracks. */
    data object ResumeOrDefault : VoiceSearchPlan

    /** Request targeting a playlist by name, with a song search fallback if no local playlist matches. */
    data class Playlist(
        val name: String,
        val fallbackQuery: String,
    ) : VoiceSearchPlan

    /** Request targeting a track, artist, or album search query. */
    data class SongQuery(
        val query: String,
    ) : VoiceSearchPlan
}

internal object VoiceSearchQuery {
    const val FOCUS_PLAYLIST = "vnd.android.cursor.item/playlist"
    const val FOCUS_ARTIST = "vnd.android.cursor.item/artist"
    const val FOCUS_ALBUM = "vnd.android.cursor.item/album"
    const val FOCUS_AUDIO = "vnd.android.cursor.item/audio"

    fun plan(request: VoiceSearchRequest): VoiceSearchPlan {
        val raw = request.rawQuery.clean()
        val title = request.title.clean()
        val artist = request.artist.clean()
        val album = request.album.clean()
        val playlist = request.playlist.clean()
        val focus = request.mediaFocus.clean()

        if (focus == FOCUS_PLAYLIST || playlist != null) {
            val playlistName = playlist ?: raw
            if (playlistName != null) {
                return VoiceSearchPlan.Playlist(
                    name = playlistName,
                    fallbackQuery = raw ?: playlistName,
                )
            }
        }

        val structuredQuery =
            when (focus) {
                FOCUS_ARTIST -> artist ?: raw
                FOCUS_ALBUM -> combineDistinct(album, artist) ?: raw
                FOCUS_AUDIO -> combineDistinct(title, artist) ?: raw
                else -> combineDistinct(title, artist) ?: combineDistinct(album, artist) ?: artist ?: raw
            }

        return if (structuredQuery != null) {
            VoiceSearchPlan.SongQuery(structuredQuery)
        } else {
            VoiceSearchPlan.ResumeOrDefault
        }
    }

    /**
     * Matches a spoken playlist name against local playlists `(id, title)`.
     * Prefers an exact case-insensitive match, then falls back to substring containment
     * (either direction) so phrases like "my chill vibes playlist" still match "Chill Vibes".
     */
    fun matchLocalPlaylist(
        spokenName: String,
        playlists: List<Pair<Long, String>>,
    ): Long? {
        val target = spokenName.normalizeForMatch()
        if (target.isEmpty()) return null

        val normalized = playlists.mapNotNull { (id, title) ->
            val cleanTitle = title.normalizeForMatch()
            if (cleanTitle.isEmpty()) null else id to cleanTitle
        }

        normalized.firstOrNull { (_, title) -> title == target }?.let { return it.first }

        return normalized
            .filter { (_, title) -> target.contains(title) || title.contains(target) }
            .maxByOrNull { (_, title) -> title.length }
            ?.first
    }

    private fun combineDistinct(
        primary: String?,
        secondary: String?,
    ): String? {
        if (primary == null) return null
        if (secondary == null) return primary
        return if (primary.contains(secondary, ignoreCase = true)) {
            primary
        } else {
            "$primary $secondary"
        }
    }

    private fun String?.clean(): String? = this?.trim()?.takeIf { it.isNotEmpty() }

    private fun String.normalizeForMatch(): String =
        trim()
            .lowercase(Locale.ROOT)
            .replace(Regex("\\s+"), " ")
}
