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

package com.maxrave.kotlinytmusicscraper.models.response

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import nl.adaptivity.xmlutil.serialization.XmlSerialName

@Serializable
data class TidalStreamResponse(
    @SerialName("data")
    val data: Data?,
    @SerialName("version")
    val version: String?,
) {
    @Serializable
    data class Data(
        @SerialName("albumPeakAmplitude")
        val albumPeakAmplitude: Double?,
        @SerialName("albumReplayGain")
        val albumReplayGain: Double?,
        @SerialName("assetPresentation")
        val assetPresentation: String?,
        @SerialName("audioMode")
        val audioMode: String?,
        @SerialName("audioQuality")
        val audioQuality: String?,
        @SerialName("bitDepth")
        val bitDepth: Int?,
        @SerialName("manifest")
        val manifest: String?,
        @SerialName("manifestHash")
        val manifestHash: String?,
        @SerialName("manifestMimeType")
        val manifestMimeType: String?,
        @SerialName("sampleRate")
        val sampleRate: Int?,
        @SerialName("trackId")
        val trackId: Int?,
        @SerialName("trackPeakAmplitude")
        val trackPeakAmplitude: Double?,
        @SerialName("trackReplayGain")
        val trackReplayGain: Double?,
    )
}

@Serializable
data class AudioData(
    val mimeType: String,
    val codecs: String,
    val encryptionType: String,
    val urls: List<String>,
)