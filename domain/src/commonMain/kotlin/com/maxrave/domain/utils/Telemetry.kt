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

package com.maxrave.domain.utils

import com.maxrave.domain.data.player.PlayerError
import kotlin.concurrent.Volatile

/** Where [Telemetry] sends its events. Only Full builds install one; FOSS leaves it null and ships no reporting code. */
interface TelemetrySink {
    fun count(
        name: String,
        attributes: Map<String, String>,
    )

    /**
     * Adds [value] to [name], summed when querying; a negative value takes back a row sent earlier with the same attributes.
     * A distribution, because iOS counters take only positive whole numbers.
     */
    fun add(
        name: String,
        value: Double,
        attributes: Map<String, String>,
    ) {}

    /** Sends what is buffered now. Blocking: call it off the main thread. */
    fun flush() {}
}

/**
 * Usage statistics, behind the Settings switch, callable from any layer the way `Logger` is.
 * Every event goes out each time it happens. Sentry adds the install (`user.id`) and the time, and
 * on Android the OS and device; [devicePersona] and [appPersona] add what it does not know.
 * Counting installs, days and the rest is done when querying (`count_unique(user.id)`, filters).
 */
object Telemetry {
    /** Bump when an event's meaning changes, so old and new numbers are not mixed. */
    const val VERSION = "2"

    @Volatile var sink: TelemetrySink? = null

    /** The Settings switch. False until the stored choice is read, so nothing leaves before it is known. */
    @Volatile var enabled: Boolean = false

    /** Set by whoever installs the sink, for what the SDK does not attach there (Desktop's OS). */
    @Volatile var devicePersona: Map<String, String> = emptyMap()

    /** Set by the app from its own state: channel, country, yt_region, app_language, signed_in. */
    @Volatile var appPersona: Map<String, String> = emptyMap()

    val isAvailable: Boolean get() = sink != null

    /** The SDK holds events up to 5 s before sending; flushing after the launch batch keeps a quick exit from losing it. */
    fun flush() {
        if (enabled) sink?.flush()
    }

    /** Counts [name] once, every time it happens, e.g. `event("screen", "screen" to "replay_mix")`. */
    fun event(
        name: String,
        vararg attributes: Pair<String, String>,
    ) {
        if (!enabled) return
        sink?.count(name, attributesOf(attributes))
    }

    /** Adds [value] to [name] with exactly [attributes] (built by [attributes]), so a -1 later can take that row back. */
    fun add(
        name: String,
        value: Double,
        attributes: Map<String, String>,
    ) {
        if (!enabled) return
        sink?.add(name, value, attributes)
    }

    /** What [event] would send: the persona, `tv` and [extra]. */
    fun attributes(vararg extra: Pair<String, String>): Map<String, String> = attributesOf(extra)

    /**
     * Tags for a player error report: what failed, where the stream came from, and the persona.
     * Error reports go out with crash reports, whatever the switch says; only metrics follow it.
     */
    fun playerErrorTags(error: PlayerError): Map<String, String> =
        devicePersona + appPersona +
            listOfNotNull(
                "error_code" to error.errorCode.toString(),
                "error_code_name" to error.errorCodeName,
                error.httpCode?.let { "http_code" to it.toString() },
                error.source?.let { "source" to it },
            )

    private fun attributesOf(extra: Array<out Pair<String, String>>): Map<String, String> =
        devicePersona + appPersona + ("tv" to VERSION) + extra
}
