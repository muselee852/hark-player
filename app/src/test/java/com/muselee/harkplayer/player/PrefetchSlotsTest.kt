package com.muselee.harkplayer.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PrefetchSlotsTest {
    private var clock = 0L
    private val slots = PrefetchSlots<String>(capacity = 3, maxAgeMs = 10_000) { clock }

    @Test fun severalEpisodesWaitAndEachIsHandedOverOnce() {
        slots.put("e2", "s2"); slots.put("e3", "s3")
        assertEquals("s3", slots.take("e3"))
        assertEquals("s2", slots.take("e2"))
        assertNull(slots.take("e3"))
    }

    @Test fun staleIsNotUsed() {
        slots.put("e2", "s2"); clock = 10_001
        assertNull(slots.take("e2"))
    }

    @Test fun oldestDroppedPastCapacity() {
        slots.put("e1", "a"); slots.put("e2", "b"); slots.put("e3", "c"); slots.put("e4", "d")
        assertNull(slots.peek("e1"))
        assertEquals("d", slots.peek("e4"))
    }
}
