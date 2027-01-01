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

package com.maxrave.data.di

import DatabaseDao
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.sqlite.SQLiteDriver
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import androidx.sqlite.execSQL
import com.maxrave.common.AppIdentity
import com.maxrave.data.dataStore.DataStoreManagerImpl
import com.maxrave.data.dataStore.createDataStoreInstance
import com.maxrave.data.dataStore.createLocalDataStore
import com.maxrave.data.db.Converters
import com.maxrave.data.db.MusicDatabase
import com.maxrave.data.db.SyncDao
import com.maxrave.data.librarysync.SyncChangeRecorder
import com.maxrave.data.librarysync.SyncPrefs
import com.maxrave.data.librarysync.createLibrarySyncDataStore
import com.maxrave.data.radio.AiArtistFilter
import com.maxrave.data.artwork.ArtworkKeeper
import com.maxrave.data.artwork.ArtworkStore
import com.maxrave.data.network.isOnMeteredNetwork
import com.maxrave.data.audioanalysis.AudioAnalysisContributor
import com.maxrave.data.genre.SongGenreFetcher
import com.maxrave.data.db.datasource.AnalyticsDatasource
import com.maxrave.data.db.datasource.LocalDataSource
import com.maxrave.data.db.getDatabaseBuilder
import com.maxrave.domain.manager.DataStoreManager
import com.maxrave.kotlinytmusicscraper.YouTube
import com.maxrave.spotify.Spotify
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import org.koin.dsl.module
import org.koin.dsl.onClose
import org.simpmusic.aiservice.AiClient
import org.simpmusic.aiservice.Lookup
import org.simpmusic.lyrics.SimpMusicLyricsClient
import kotlin.time.ExperimentalTime
import org.simpmusic.autoeq.AutoEq

/** How much of the database each connection keeps in memory; null leaves it at SQLite's 2 MB. Room opens five of them. */
var databaseCacheKb: Int? = null

private class CacheLimitedDriver(
    private val driver: SQLiteDriver,
    private val cacheKb: Int,
) : SQLiteDriver by driver {
    override fun open(fileName: String) = driver.open(fileName).also { it.execSQL("PRAGMA cache_size = -$cacheKb") }
}

@OptIn(ExperimentalTime::class)
val databaseModule =
    module {
        single(createdAtStart = true) {
            Converters()
        }
        // Database
        single(createdAtStart = true) {
            getDatabaseBuilder(
                get<Converters>()
            )
                .setDriver(BundledSQLiteDriver().let { driver -> databaseCacheKb?.let { CacheLimitedDriver(driver, it) } ?: driver })
                .setQueryCoroutineContext(Dispatchers.IO)
                .build()
        }
        // DatabaseDao
        single(createdAtStart = true) {
            get<MusicDatabase>().getDatabaseDao()
        }
        // Library sync (#2663): its own small preferences file, its DAO, and the recorder every
        // write to a synced item goes through.
        single(createdAtStart = true) {
            get<MusicDatabase>().getSyncDao()
        }
        single(createdAtStart = true) {
            SyncPrefs(createLibrarySyncDataStore())
        }
        single(createdAtStart = true) {
            SyncChangeRecorder(get<SyncDao>(), get<SyncPrefs>(), always = get<AppIdentity>().isWatch)
        }
        // LocalDataSource
        single(createdAtStart = true) {
            LocalDataSource(get<DatabaseDao>(), get<MusicDatabase>(), get<SyncChangeRecorder>())
        }
        // AnalyticsDatasource
        single(createdAtStart = true) {
            AnalyticsDatasource(get<DatabaseDao>(), get<SyncChangeRecorder>())
        }
        // Datastore
        single(createdAtStart = true) {
            createDataStoreInstance()
        }
        // DatastoreManager
        single<DataStoreManager>(createdAtStart = true) {
            DataStoreManagerImpl(get<DataStore<Preferences>>())
        }

        // Move YouTube from Singleton to Koin DI
        single(createdAtStart = true) {
            YouTube()
        }

        // AiSList, cached in its own file outside the settings backup (see AiArtistFilter).
        single(createdAtStart = true) {
            AiArtistFilter(get<YouTube>(), get<DataStoreManager>(), createLocalDataStore("ai_artist_list"))
        }

        // The pictures that stay: covers the user picked, and the covers of downloads. Closed with Koin,
        // since iOS starts the app over inside the process, and two of them would delete beside each other.
        single(createdAtStart = true) {
            ArtworkStore()
        }.onClose { it?.close() }
        single(createdAtStart = true) {
            ArtworkKeeper(get<LocalDataSource>().getDownloadCovers(), get<ArtworkStore>(), ::isOnMeteredNetwork).also {
                // The watch has its own covers and its own image loader.
                if (!get<AppIdentity>().isWatch) it.start()
            }
        }.onClose { it?.close() }

        // The one place genres are looked up and stored (song.genres, database 34).
        single {
            SongGenreFetcher(get<LocalDataSource>(), get<YouTube>(), get<DataStoreManager>())
        }

        // Shares a listened song's loudness, length, BPM, key and genres with the lyrics server.
        single {
            AudioAnalysisContributor(
                get<LocalDataSource>(),
                get<SongGenreFetcher>(),
                get<SimpMusicLyricsClient>(),
                get<DataStoreManager>(),
            )
        }

        single(createdAtStart = true) {
            Spotify()
        }

        single(createdAtStart = true) {
            AiClient()
        }

        single {
            Lookup()
        }

        single(createdAtStart = true) {
            SimpMusicLyricsClient()
        }

        // Not created at start, unlike the rest: nothing needs it until someone opens the AutoEq
        // picker, and it holds an HTTP client the vast majority of sessions never use.
        single {
            AutoEq()
        }
    }