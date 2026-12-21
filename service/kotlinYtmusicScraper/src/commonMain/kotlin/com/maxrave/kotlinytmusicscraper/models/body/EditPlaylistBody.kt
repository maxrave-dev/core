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

package com.maxrave.kotlinytmusicscraper.models.body

import com.maxrave.kotlinytmusicscraper.models.Context
import kotlinx.serialization.Serializable

@Serializable
data class EditPlaylistBody(
    val context: Context,
    val playlistId: String,
    val actions: List<Action>,
) {
    @Serializable
    data class Action(
        val action: String = "ACTION_SET_PLAYLIST_NAME",
        val playlistName: String? = null,
        val addedVideoId: String? = null,
        val removedVideoId: String? = null,
        val setVideoId: String? = null,
        val movedSetVideoIdSuccessor: String? = null,
        // Set only by ACTION_SET_CUSTOM_THUMBNAIL; the blob comes from the two-step upload in
        // Ytmusic.uploadPlaylistCustomThumbnail.
        val addedCustomThumbnail: AddedCustomThumbnail? = null,
    )

    /**
     * The uploaded image, referenced by the blob id the upload endpoint hands back.
     *
     * [imageKey] is fixed: YouTube Music only accepts one image slot per playlist, and it names
     * that slot `studio_square_thumbnail`. It is sent as a literal rather than derived because the
     * server rejects the action without it.
     */
    @Serializable
    data class AddedCustomThumbnail(
        val playlistScottyEncryptedBlobId: String,
        val imageKey: ImageKey = ImageKey(),
    ) {
        @Serializable
        data class ImageKey(
            val name: String = "studio_square_thumbnail",
            val type: String = "PLAYLIST_IMAGE_TYPE_CUSTOM_THUMBNAIL",
        )
    }
}