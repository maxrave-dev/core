package org.simpmusic.teal

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class TealTest {
    @Test
    fun tidIsThirteenSortableChars() {
        val a = newTid(1_700_000_000_000_000L)
        val b = newTid(1_700_000_000_000_001L)
        assertEquals(13, a.length)
        assertTrue(a.all { it in "234567abcdefghijklmnopqrstuvwxyz" })
        // The first char carries the top bits, which a 53-bit microsecond time keeps below 'j'.
        assertTrue(a[0] in "234567abcdefghij")
        assertTrue(a < b || a.take(11) == b.take(11))
    }

    @Test
    fun isoTimeIsUtc() {
        assertEquals("2026-12-20T00:00:00Z", isoTime(1_797_724_800L))
    }
}
