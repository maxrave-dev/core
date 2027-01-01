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

package com.maxrave.domain.data.entities

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity
data class GoogleAccountEntity(
    @PrimaryKey(autoGenerate = false)
    val email: String = "",
    val name: String = "",
    val thumbnailUrl: String = "",
    val pageId: String? = null,
    // `authuser` index of the Google account owning this channel inside the cookie's
    // browser session. @ColumnInfo(defaultValue) is REQUIRED: Room AutoMigration adds this
    // NOT NULL column and needs a SQL default to backfill existing rows.
    @ColumnInfo(defaultValue = "0")
    val authUser: Int = 0,
    val cache: String? = null,
    val isUsed: Boolean = false,
    val netscapeCookie: String? = null,
    /** The browser profile this sign-in was imported from (BrowserProfile.key), null when it came any other way. */
    val browserProfile: String? = null,
)