package com.maxrave.kotlinytmusicscraper

/**
 * One VISIONOS player request, field for field as an extractor on Android sends it. Both send the
 * same body (`prepareJsonBuilder`: clientName, clientVersion, clientScreen WATCH, platform MOBILE,
 * visitorData, deviceMake Apple, deviceModel, osName visionOS, osVersion, hl, gl, utcOffsetMinutes 0,
 * request, user) to `youtubei.googleapis.com/youtubei/v1/player?prettyPrint=false&t=…&id=…`, with a
 * visitor id fetched from innertube's own `visitor_id` endpoint for every request. They differ in the
 * client they claim to be, where they fetch that visitor id, and their language.
 */
internal class VisionOsShape(
    val clientVersion: String,
    val deviceModel: String,
    val osVersion: String,
    val visitorIdUrl: String,
    val hl: String,
    val gl: String,
    /** The country closing the user agent; empty for a localization without one. */
    val userAgentCountry: String,
    val visitorIdAcceptLanguage: String,
    val playerAcceptLanguage: String,
) {
    /** `getVisionOsUserAgent`: the OS version is written 25_6_0 for 25.6.0.23O471. */
    val userAgent: String
        get() =
            "com.google.visionos.youtube/$clientVersion($deviceModel; U; CPU visionOS " +
                "${osVersion.split('.').take(3).joinToString("_")} like Mac OS X; $userAgentCountry)"

    companion object {
        /**
         * PipePipeExtractor 78e6f0d162 (`fetchVisionOsJsonPlayer`, `ClientsConstants`). The player call
         * runs under `getPlayerRequestLocalization()`, `Localization("en")` with no country, so hl is
         * "en", the user agent ends in "; )" and Accept-Language is "en"; the visitor_id call takes the
         * downloader's default, en-GB. The content country is `ContentCountry.DEFAULT`, GB, since the
         * app never sets PipePipe's. The visitor id comes from googleapis.
         */
        val PIPEPIPE =
            VisionOsShape(
                clientVersion = "1.02",
                deviceModel = "RealityDevice14,1",
                osVersion = "25.6.0.23O471",
                visitorIdUrl = "https://youtubei.googleapis.com/youtubei/v1/visitor_id",
                hl = "en",
                gl = "GB",
                userAgentCountry = "",
                visitorIdAcceptLanguage = "en-GB, en;q=0.9",
                playerAcceptLanguage = "en",
            )

        /**
         * BravePipeExtractor 405cae1209 (`YoutubeStreamHelper.getVisionOsPlayerResponse`,
         * `ClientsConstants`). Both calls run under the service's localization, en-GB (the app never
         * sets BravePipe's either), so hl is "en-GB" and the user agent ends in "; GB)". The visitor id
         * comes from www.youtube.com.
         */
        val BRAVEPIPE =
            VisionOsShape(
                clientVersion = "1.04",
                deviceModel = "RealityDevice17,1",
                osVersion = "26.6.0.23O770",
                visitorIdUrl = "https://www.youtube.com/youtubei/v1/visitor_id",
                hl = "en-GB",
                gl = "GB",
                userAgentCountry = "GB",
                visitorIdAcceptLanguage = "en-GB, en;q=0.9",
                playerAcceptLanguage = "en-GB, en;q=0.9",
            )
    }
}
