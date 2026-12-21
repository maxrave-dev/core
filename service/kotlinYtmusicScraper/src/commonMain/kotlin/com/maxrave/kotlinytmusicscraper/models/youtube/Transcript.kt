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

package com.maxrave.kotlinytmusicscraper.models.youtube

import com.mohamedrejeb.ksoup.entities.KsoupEntities
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import nl.adaptivity.xmlutil.serialization.XmlValue

@Serializable
@SerialName("transcript")
data class Transcript(
    val text: List<Text>,
) {
    @Serializable
    @SerialName("text")
    data class Text(
        val start: String,
        val dur: String,
        @XmlValue(true) val content: String,
    )
}

fun Transcript.tryDecodeText(): Transcript {
    return copy(
        text = this.text.map {
            it.copy(
                content = KsoupEntities.decodeHtml(it.content)
            )
        }
    )
}