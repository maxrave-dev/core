package com.maxrave.kotlinytmusicscraper.extractor

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class VideoUnavailableTest {
    @Test
    fun reasonsNamingTheVideoAsGone() {
        assertTrue(namesVideoAsGone("Video unavailable"))
        assertTrue(namesVideoAsGone("This video is not available"))
        assertTrue(namesVideoAsGone("This video is unavailable"))
        assertTrue(namesVideoAsGone("This video has been removed by the uploader"))
        assertTrue(namesVideoAsGone("Got error: \"This video is not available\""))
    }

    @Test
    fun refusalsAimedAtTheClientOrSession() {
        assertFalse(namesVideoAsGone("The page needs to be reloaded."))
        assertFalse(namesVideoAsGone("This content is not available on this app."))
        assertFalse(namesVideoAsGone("Video unavailable. Please try again later."))
        assertFalse(namesVideoAsGone("Sign in to confirm you're not a bot"))
        assertFalse(namesVideoAsGone(""))
        assertFalse(namesVideoAsGone(null))
    }

    @Test
    fun translatedReasonsAreNotRead() {
        // The reason must be asked for in English first: a translation is never matched.
        assertFalse(namesVideoAsGone("Video non disponibile"))
        assertFalse(namesVideoAsGone("Video không khả dụng"))
    }
}
