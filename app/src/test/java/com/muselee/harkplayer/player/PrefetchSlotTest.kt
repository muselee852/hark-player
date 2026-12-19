package com.muselee.harkplayer.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PrefetchSlotTest {
    private var clock = 0L
    private val slot = PrefetchSlot<String>(maxAgeMs = 10_000) { clock }

    @Test fun sameEpisodeGetsTheReadyStreamOnce() {
        slot.put("show|line|2", "stream")
        assertTrue(slot.has("show|line|2"))
        assertEquals("stream", slot.take("show|line|2"))
        assertNull(slot.take("show|line|2"))
    }

    @Test fun anotherEpisodeGetsNothingAndClearsIt() {
        slot.put("show|line|2", "stream")
        assertNull(slot.take("show|line|5"))
        assertFalse(slot.has("show|line|2"))
    }

    @Test fun staleStreamIsNotUsed() {
        slot.put("show|line|2", "stream")
        clock = 10_001
        assertFalse(slot.has("show|line|2"))
        assertNull(slot.take("show|line|2"))
    }
}
