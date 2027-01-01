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

package com.maxrave.data.browserlogin

import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import com.maxrave.domain.repository.BrowserLoginException
import com.maxrave.domain.repository.BrowserLoginFailure
import com.maxrave.domain.repository.BrowserProfileStatus
import java.nio.file.Files
import java.nio.file.Path
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

/** Every search root is a synthetic home/application directory; no real browser is inspected. */
class BrowserProfileDiscoveryTest {
    @Test
    fun installedChromeIsNotHiddenWhenNoCookieFileCanBeDiscovered() = fixture { home, applications ->
        Files.createDirectories(applications.resolve("Google Chrome.app"))
        val repository = repository(home, applications)
        val profiles = runBlocking { repository.profiles() }
        assertEquals(listOf("Chrome"), profiles.map { it.browser })
        assertEquals(BrowserProfileStatus.NO_COOKIES, profiles.single().status)
    }

    @Test
    fun existingDefaultProfileIsListedBeforeItsFirstYouTubeCookie() = fixture { home, applications ->
        Files.createDirectories(applications.resolve("Google Chrome.app"))
        Files.createDirectories(home.resolve("Library/Application Support/Google/Chrome/Default"))
        val repository = repository(home, applications)
        val profiles = runBlocking { repository.profiles() }
        assertEquals("Default", profiles.single().name)
        assertEquals(BrowserProfileStatus.NO_COOKIES, profiles.single().status)
    }

    @Test
    fun localStateProfilesDoNotDependOnSuccessfulCookieOrDirectoryDiscovery() = fixture { home, applications ->
        Files.createDirectories(applications.resolve("Google Chrome.app"))
        val root = Files.createDirectories(home.resolve("Library/Application Support/Google/Chrome"))
        Files.writeString(root.resolve("Local State"), """{"profile":{"info_cache":{"Work":{"name":"Work profile"}}}}""")
        val repository = repository(home, applications)
        val profiles = runBlocking { repository.profiles() }
        assertEquals(listOf("Work profile"), profiles.map { it.name })
        assertEquals(BrowserProfileStatus.NO_COOKIES, profiles.single().status)
    }

    @Test
    fun absentChromeIsNotInvented() = fixture { home, applications ->
        val repository = repository(home, applications)
        assertTrue(runBlocking { repository.profiles() }.isEmpty())
    }

    @Test
    fun leftoverChromiumFoldersDoNotInventUninstalledBrowsers() = fixture { home, applications ->
        val support = home.resolve("Library/Application Support")
        listOf("Google/Chrome", "Google/Chrome Beta", "Google/Chrome Canary", "Google/Chrome Dev", "Chromium", "BraveSoftware/Brave-Browser", "Microsoft Edge", "Vivaldi", "com.operasoftware.Opera", "Arc/User Data").forEach {
            Files.createDirectories(support.resolve(it).resolve("Default"))
        }
        Files.createDirectories(applications.resolve("Google Chrome.app"))
        val profiles = runBlocking { repository(home, applications).profiles() }
        assertEquals(setOf("Chrome"), profiles.map { it.browser }.toSet())
    }

    @Test
    fun leftoverGeckoProfilesDoNotInventUninstalledBrowsers() = fixture { home, applications ->
        val support = home.resolve("Library/Application Support")
        listOf("Firefox", "zen", "LibreWolf").forEach { folder ->
            val directory = Files.createDirectories(support.resolve(folder))
            Files.writeString(directory.resolve("profiles.ini"), "[Profile0]\nName=Default\nIsRelative=1\nPath=Profiles/default\n")
        }
        Files.createDirectories(applications.resolve("Zen.app"))
        val profiles = runBlocking { repository(home, applications).profiles() }
        assertEquals(setOf("Zen"), profiles.map { it.browser }.toSet())
    }

    /** The key is what an account keeps, and a later run of the app has only that. */
    @Test
    fun aProfileIsReadAgainByItsKeyAlone() = fixture { home, applications ->
        Files.createDirectories(applications.resolve("Zen.app"))
        val zen = Files.createDirectories(home.resolve("Library/Application Support/zen/Profiles/default"))
        Files.writeString(zen.resolve("../../profiles.ini").normalize(), "[Profile0]\nName=Default\nIsRelative=1\nPath=Profiles/default\n")
        BundledSQLiteDriver().open(zen.resolve("cookies.sqlite").toString()).use { database ->
            listOf(
                "PRAGMA user_version=16",
                "CREATE TABLE moz_cookies(host TEXT, name TEXT, value TEXT, path TEXT, expiry INTEGER, isSecure INTEGER, isHttpOnly INTEGER, originAttributes TEXT)",
                "INSERT INTO moz_cookies VALUES ('.youtube.com', 'SAPISID', 'synthetic', '/', 1900000000000, 1, 1, '')",
            ).forEach { sql -> database.prepare(sql).use { it.step() } }
        }
        val profile = runBlocking { repository(home, applications).profiles() }.single()
        assertEquals(false, profile.keychain)
        assertEquals("SAPISID=synthetic", runBlocking { repository(home, applications).youTubeCookiesAgain(profile.key) }.cookie)
        val gone = assertFailsWith<BrowserLoginException> { runBlocking { repository(home, applications).youTubeCookiesAgain("Zen:gone") } }
        assertEquals(BrowserLoginFailure.NO_COOKIES, gone.reason)
    }

    private fun repository(home: Path, applications: Path) = BrowserLoginRepositoryImpl(
        home, "Mac OS X", listOf(applications), BrowserCookieSnapshot(home.resolve("snapshots")),
    )

    private fun fixture(block: (Path, Path) -> Unit) {
        val root = Files.createTempDirectory("browser-profile-fixture-")
        try {
            block(Files.createDirectory(root.resolve("home")), Files.createDirectory(root.resolve("applications")))
        } finally {
            root.toFile().deleteRecursively()
        }
    }
}
