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

package com.maxrave.data.mediaservice

import com.maxrave.domain.data.entities.SongEntity
import com.maxrave.domain.repository.DiscordRepository
import com.my.kizzy.DiscordRPC
import org.simpmusic.discord.DiscordRpc

/**
 * The Rich Presence connection a playback handler holds. A Full build talks to Discord through
 * [DiscordRpc] with an OAuth token; a FOSS build keeps kizzy's [DiscordRPC] and the user's token.
 */
internal interface RichPresenceClient {
    suspend fun updateSong(
        progressMs: Long,
        durationMs: Long,
        speed: Float,
        song: SongEntity,
    ): Result<Unit>

    fun isRpcRunning(): Boolean

    fun closeRPC()
}

/** Null when there is no token to connect with. */
internal suspend fun createRichPresenceClient(discordRepository: DiscordRepository): RichPresenceClient? {
    if (discordRepository.isOAuth) {
        val rpc = DiscordRpc { forceRefresh -> discordRepository.accessToken(forceRefresh) }
        return object : RichPresenceClient {
            override suspend fun updateSong(
                progressMs: Long,
                durationMs: Long,
                speed: Float,
                song: SongEntity,
            ) = rpc.updateSong(progressMs, durationMs, speed, song)

            override fun isRpcRunning() = rpc.isRpcRunning()

            override fun closeRPC() = rpc.closeRPC()
        }
    }
    val token = discordRepository.accessToken() ?: return null
    val rpc = DiscordRPC(token)
    return object : RichPresenceClient {
        override suspend fun updateSong(
            progressMs: Long,
            durationMs: Long,
            speed: Float,
            song: SongEntity,
        ) = rpc.updateSong(progressMs, durationMs, speed, song)

        override fun isRpcRunning() = rpc.isRpcRunning()

        override fun closeRPC() = rpc.closeRPC()
    }
}
