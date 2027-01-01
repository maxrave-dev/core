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

package com.maxrave.data.db

import DatabaseDao
import androidx.room.AutoMigration
import androidx.room.ConstructedBy
import androidx.room.RoomDatabaseConstructor
import androidx.room.Database
import androidx.room.RoomDatabase
import androidx.room.TypeConverters
import androidx.room.execSQL
import androidx.room.useWriterConnection
import com.maxrave.domain.data.entities.AgentMemoryEntity
import com.maxrave.domain.data.entities.AlbumEntity
import com.maxrave.domain.data.entities.ArtistEntity
import com.maxrave.domain.data.entities.ArtistMotionEntity
import com.maxrave.domain.data.entities.AutoEqCurveEntity
import com.maxrave.domain.data.entities.AutoEqEntryEntity
import com.maxrave.domain.data.entities.AutoEqIndexMetaEntity
import com.maxrave.domain.data.entities.BlockedArtistEntity
import com.maxrave.domain.data.entities.BlockedSongEntity
import com.maxrave.domain.data.entities.CarPinnedPlaylistEntity
import com.maxrave.domain.data.entities.DeletedLyricsEntity
import com.maxrave.domain.data.entities.EpisodeEntity
import com.maxrave.domain.data.entities.EqualizerOutputEntity
import com.maxrave.domain.data.entities.EqualizerPresetEntity
import com.maxrave.domain.data.entities.FollowedArtistSingleAndAlbum
import com.maxrave.domain.data.entities.GoogleAccountEntity
import com.maxrave.domain.data.entities.LocalPlaylistEntity
import com.maxrave.domain.data.entities.LyricsEntity
import com.maxrave.domain.data.entities.NewFormatEntity
import com.maxrave.domain.data.entities.NotificationEntity
import com.maxrave.domain.data.entities.PairSongLocalPlaylist
import com.maxrave.domain.data.entities.PlaybackPositionEntity
import com.maxrave.domain.data.entities.PlaylistEntity
import com.maxrave.domain.data.entities.PodcastsEntity
import com.maxrave.domain.data.entities.QueueEntity
import com.maxrave.domain.data.entities.RecognizedSongEntity
import com.maxrave.domain.data.entities.SearchHistory
import com.maxrave.domain.data.entities.SetVideoIdEntity
import com.maxrave.domain.data.entities.SongEntity
import com.maxrave.domain.data.entities.SongInfoEntity
import com.maxrave.domain.data.entities.SpeedDialPinEntity
import com.maxrave.domain.data.entities.TranslatedLyricsEntity
import com.maxrave.domain.data.entities.WatchDeviceEntity
import com.maxrave.domain.data.entities.WatchItemEntity
import com.maxrave.domain.data.entities.YourYouTubePlaylistList
import com.maxrave.domain.data.entities.analytics.EventArtistEntity
import com.maxrave.domain.data.entities.analytics.PlaybackEventEntity
import com.maxrave.domain.data.entities.sync.SyncChangeEntity
import com.maxrave.domain.data.entities.PendingDownloadEntity

@Database(
    entities = [
        NewFormatEntity::class, SongInfoEntity::class, SearchHistory::class, SongEntity::class, ArtistEntity::class,
        AlbumEntity::class, PlaylistEntity::class, LocalPlaylistEntity::class, LyricsEntity::class, QueueEntity::class,
        SetVideoIdEntity::class, PairSongLocalPlaylist::class, GoogleAccountEntity::class, FollowedArtistSingleAndAlbum::class,
        NotificationEntity::class, TranslatedLyricsEntity::class, PodcastsEntity::class, EpisodeEntity::class,
        YourYouTubePlaylistList::class, PlaybackEventEntity::class, EventArtistEntity::class,
        AutoEqEntryEntity::class, AutoEqIndexMetaEntity::class, AutoEqCurveEntity::class,
        ArtistMotionEntity::class, SyncChangeEntity::class, DeletedLyricsEntity::class,
        BlockedSongEntity::class, BlockedArtistEntity::class, PlaybackPositionEntity::class, RecognizedSongEntity::class,
        EqualizerPresetEntity::class, EqualizerOutputEntity::class, PendingDownloadEntity::class,
        CarPinnedPlaylistEntity::class, AgentMemoryEntity::class, WatchItemEntity::class, WatchDeviceEntity::class,
        SpeedDialPinEntity::class,
    ],
    version = 39,
    exportSchema = true,
    autoMigrations = [
        AutoMigration(from = 2, to = 3), AutoMigration(
            from = 1,
            to = 3,
        ), AutoMigration(from = 3, to = 4), AutoMigration(from = 2, to = 4), AutoMigration(
            from = 3,
            to = 5,
        ), AutoMigration(4, 5), AutoMigration(6, 7), AutoMigration(
            7,
            8,
            spec = AutoMigration7_8::class,
        ), AutoMigration(8, 9),
        AutoMigration(9, 10),
        AutoMigration(from = 11, to = 12, spec = AutoMigration11_12::class),
        AutoMigration(13, 14),
        AutoMigration(14, 15),
        AutoMigration(15, 16),
        AutoMigration(16, 17),
        AutoMigration(17, 18),
        AutoMigration(16, 18),
        AutoMigration(15, 18),
        AutoMigration(18, 19),
        AutoMigration(17, 19),
        AutoMigration(16, 19),
        AutoMigration(19, 20),
        AutoMigration(18, 20),
        AutoMigration(17, 20),
        AutoMigration(20, 21),
        AutoMigration(19, 21),
        AutoMigration(18, 21),
        AutoMigration(21, 22),
        AutoMigration(20, 22),
        AutoMigration(19, 22),
        AutoMigration(22, 23),
        AutoMigration(21, 23),
        AutoMigration(20, 23),
        AutoMigration(23, 24),
        AutoMigration(22, 24),
        AutoMigration(21, 24),
        // 25 adds the AutoEq cache. Three new tables and nothing else, so Room generates
        // the migration itself — no spec, and no path by which existing rows can be touched.
        AutoMigration(24, 25),
        AutoMigration(23, 25),
        AutoMigration(22, 25),
        // 26 adds GoogleAccountEntity.authUser (NOT NULL, SQL default 0), nothing else.
        AutoMigration(25, 26),
        AutoMigration(24, 26),
        AutoMigration(23, 26),
        // 27 adds artist_motion. One new table and nothing else, so Room generates the migration
        // itself — no spec, and no path by which an existing row can be touched.
        AutoMigration(26, 27),
        AutoMigration(25, 27),
        AutoMigration(24, 27),
        // 28 is library sync (#2663): the sync_change table, plus nullable syncId columns (each with a
        // unique index, which SQLite lets hold any number of NULLs) on local_playlist and
        // playback_event, and playback_event.deviceId. Only additions, so Room generates it.
        AutoMigration(27, 28),
        AutoMigration(26, 28),
        AutoMigration(25, 28),
        // 29 adds deleted_lyrics, the lyrics the user deleted. One new table and nothing else.
        AutoMigration(28, 29),
        AutoMigration(27, 29),
        AutoMigration(26, 29),
        // 30 adds lyrics.pickedFrom and lyrics.pickedId, both nullable: the copy the user picked, and where from.
        AutoMigration(29, 30),
        AutoMigration(28, 30),
        AutoMigration(27, 30),
        // 31 adds blocked_song, blocked_artist, playback_position and recognized_song. Four new tables and nothing else.
        AutoMigration(30, 31),
        AutoMigration(29, 31),
        AutoMigration(28, 31),
        // 32 adds equalizer_preset and equalizer_output. Two new tables and nothing else.
        AutoMigration(31, 32),
        AutoMigration(30, 32),
        AutoMigration(29, 32),
        // 33 adds pending_download, the downloads paused or failed until Resume or Retry. One new table and nothing else.
        AutoMigration(32, 33),
        AutoMigration(31, 33),
        AutoMigration(30, 33),
        AutoMigration(29, 33),
        // 34 adds song.genres, nullable, nothing else: YouTube Music's genre chips per song, null until looked up.
        AutoMigration(33, 34),
        AutoMigration(32, 34),
        AutoMigration(31, 34),
        AutoMigration(30, 34),
        AutoMigration(29, 34),
        // 35 adds car_pinned_playlist, the playlists pinned for Android Auto. One new table and nothing else.
        AutoMigration(34, 35),
        AutoMigration(33, 35),
        AutoMigration(32, 35),
        AutoMigration(31, 35),
        AutoMigration(30, 35),
        AutoMigration(29, 35),
        // 36 adds agent_memory, what the agent remembers about the user. One new table and nothing else.
        AutoMigration(35, 36),
        AutoMigration(34, 36),
        AutoMigration(33, 36),
        AutoMigration(32, 36),
        AutoMigration(31, 36),
        AutoMigration(30, 36),
        AutoMigration(29, 36),
        // 37 adds watch_item and watch_device, what the Wear OS app holds. Two new tables and nothing else.
        AutoMigration(36, 37),
        AutoMigration(35, 37),
        AutoMigration(34, 37),
        AutoMigration(33, 37),
        AutoMigration(32, 37),
        AutoMigration(31, 37),
        AutoMigration(30, 37),
        AutoMigration(29, 37),
        // 38 adds GoogleAccountEntity.browserProfile, nullable, nothing else: where an imported sign-in is read again.
        AutoMigration(37, 38),
        AutoMigration(36, 38),
        AutoMigration(35, 38),
        AutoMigration(34, 38),
        AutoMigration(33, 38),
        AutoMigration(32, 38),
        AutoMigration(31, 38),
        AutoMigration(30, 38),
        AutoMigration(29, 38),
        // 39 adds speed_dial_pin, what is pinned to Home's Speed dial. One new table and nothing else.
        AutoMigration(38, 39),
        AutoMigration(37, 39),
        AutoMigration(36, 39),
        AutoMigration(35, 39),
        AutoMigration(34, 39),
        AutoMigration(33, 39),
        AutoMigration(32, 39),
        AutoMigration(31, 39),
        AutoMigration(30, 39),
        AutoMigration(29, 39),
    ],
)
@ConstructedBy(MusicDatabaseConstructor::class)
@TypeConverters(Converters::class)
abstract class MusicDatabase : RoomDatabase() {
    abstract fun getDatabaseDao(): DatabaseDao

    abstract fun getSyncDao(): SyncDao

    /**
     * Rewrite the database file so the pages a bulk delete freed go back to the filesystem.
     *
     * It lives here rather than on the DAO because the DAO has no way to ask for a **writer**
     * connection. `DatabaseDao.raw()` is the only door out to arbitrary SQL, and Room cannot parse
     * what a `@RawQuery` will do, so it generates `performSuspending(__db, isReadOnly = true, ...)`
     * for it — while a parsed `@Query` that deletes gets `isReadOnly = false`. Reader connections
     * are opened with `PRAGMA query_only = 1`, under which VACUUM fails outright with "attempt to
     * write a readonly database". `PRAGMA wal_checkpoint` is accepted on that very same connection,
     * which is why the sibling `DatabaseDao.checkpoint()` works and hid this for so long.
     *
     * [execSQL] prepares and steps the statement without opening a transaction, which is required:
     * SQLite refuses VACUUM inside one. Do not wrap this call in [androidx.room.Transactor.withTransaction].
     */
    suspend fun vacuum() {
        useWriterConnection { it.execSQL("VACUUM") }
    }

    /**
     * Writes a consistent copy of the whole database to [path] with `VACUUM INTO`, which reads inside one
     * transaction and so never copies a half-written state. Library sync takes one before a merge that
     * deletes something. Needs the writer connection for the same reason as [vacuum], and the bundled
     * SQLite every platform uses here, since `VACUUM INTO` arrived in SQLite 3.27.
     */
    suspend fun backupTo(path: String) {
        val quoted = path.replace("'", "''")
        useWriterConnection { it.execSQL("VACUUM INTO '$quoted'") }
    }
}

expect fun getDatabaseBuilder(converters: Converters): RoomDatabase.Builder<MusicDatabase>

expect fun getDatabasePath(): String
@Suppress("KotlinNoActualForExpect")
expect object MusicDatabaseConstructor : RoomDatabaseConstructor<MusicDatabase> {
    override fun initialize(): MusicDatabase
}
