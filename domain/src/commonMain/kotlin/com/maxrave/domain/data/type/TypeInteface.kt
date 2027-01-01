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

package com.maxrave.domain.data.type

/**
 * This is file which define the type of multiple data in interface type.
 * Eg: Combine all playlist data class to an interface, Combine all content data class for Home screen to an interface, etc
 */
interface HomeContentType

/**
 * All item can be used in Library screen
 * - Playlist
 * - Local Playlist
 * - Favorite Playlist
 * - Downloaded Playlist
 * - Recently Added: Song, Album, Artist, Playlist
 */
interface LibraryType

/**
 * I created this Type, may be we read this code, we will not understand why PlaylistType is HomeContentType
 * HomeContentType is used in Home screen, btw PlaylistType also used in Home screen, but PlaylistType is specific type for Playlist only
 * In Library Screen, I reused Home Content Composable, so the PlaylistType is inherited from HomeContentType
 */
interface PlaylistType :
    HomeContentType,
    LibraryType {
    enum class Type {
        YOUTUBE_PLAYLIST,
        RADIO,
        LOCAL,
        ALBUM,
        PODCAST,
    }

    fun playlistType(): Type
}

interface ArtistType

interface RecentlyType : LibraryType {
    enum class Type {
        SONG,
        ALBUM,
        ARTIST,
        PLAYLIST,
    }

    fun objectType(): Type
}

/**
 * All item can be used in Search screen
 */
interface SearchResultType {
    enum class Type {
        SONG,
        VIDEO,
        PLAYLIST,
        ALBUM,
        ARTIST,
        PODCAST,
    }

    fun objectType(): Type
}