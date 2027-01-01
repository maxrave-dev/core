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

package com.maxrave.data.repository

import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteDatabase.OPEN_READONLY
import android.webkit.CookieManager
import com.maxrave.domain.data.model.cookie.CookieItem
import java.io.File
import java.net.Authenticator
import java.net.PasswordAuthentication

actual fun setProxyAuthenticator(username: String, password: String) {
    Authenticator.setDefault(
        object : Authenticator() {
            override fun getPasswordAuthentication(): PasswordAuthentication? {
                if (requestorType == RequestorType.PROXY) {
                    return PasswordAuthentication(username, password.toCharArray())
                }
                return null
            }
        },
    )
}

actual fun clearProxyAuthenticator() {
    Authenticator.setDefault(null)
}

actual fun getCookies(url: String, packageName: String): CookieItem {
        return try {
            val projection =
                arrayOf(
                    CookieItem.HOST,
                    CookieItem.EXPIRY,
                    CookieItem.PATH,
                    CookieItem.NAME,
                    CookieItem.VALUE,
                    CookieItem.SECURE,
                )
            CookieManager.getInstance().flush()
            val cookieList = mutableListOf<CookieItem.Content>()
            val dbPath =
                File("/data/data/${packageName}/").walkTopDown().find { it.name == "Cookies" }
                    ?: throw Exception("Cookies File not found!")

            val db =
                SQLiteDatabase.openDatabase(
                    dbPath.absolutePath,
                    null,
                    OPEN_READONLY,
                )
            db
                .query(
                    "cookies",
                    projection,
                    null,
                    null,
                    null,
                    null,
                    null,
                ).run {
                    while (moveToNext()) {
                        val expiry = getLong(getColumnIndexOrThrow(CookieItem.EXPIRY))
                        val name = getString(getColumnIndexOrThrow(CookieItem.NAME))
                        val value = getString(getColumnIndexOrThrow(CookieItem.VALUE))
                        val path = getString(getColumnIndexOrThrow(CookieItem.PATH))
                        val secure = getLong(getColumnIndexOrThrow(CookieItem.SECURE)) == 1L
                        val hostKey = getString(getColumnIndexOrThrow(CookieItem.HOST))

                        val host = if (hostKey[0] != '.') ".$hostKey" else hostKey
                        cookieList.add(
                            CookieItem.Content(
                                domain = host,
                                name = name,
                                value = value,
                                isSecure = secure,
                                expiresUtc = expiry,
                                hostKey = host,
                                path = path,
                            ),
                        )
                    }
                    close()
                }
            db.close()
            CookieItem(url, cookieList)
        } catch (e: Exception) {
            e.printStackTrace()
            CookieItem(url, emptyList())
        }
}