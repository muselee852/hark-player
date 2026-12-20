package com.muselee.harkplayer.download

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** User 12-20: open / seek pull with more connections, then settle on the fixed 16. */
class BurstPolicyTest {
    private var now = 0L
    private val mb = 1L shl 20
    private val p = BurstPolicy(32, 16, leadBytes = 256 * mb, maxMs = 90_000) { now }

    @Test fun steadyUntilStarted() { assertFalse(p.active); assertEquals(16, p.limit) }

    @Test fun burstsAfterOpenOrSeekUntilLeadIsCached() {
        p.start(); assertEquals(32, p.limit)
        assertFalse(p.check(100 * mb)); assertEquals(32, p.limit)
        assertTrue(p.check(256 * mb)); assertEquals(16, p.limit)
        assertFalse(p.check(300 * mb)) // reports the end only once
        p.start(); assertEquals(32, p.limit) // the next seek bursts again
    }

    @Test fun burstEndsAfterMaxTimeEvenWithoutLead() {
        p.start(); now = 89_999; assertFalse(p.check(-1)); now = 90_000; assertTrue(p.check(-1)); assertEquals(16, p.limit)
    }

    @Test fun throttleStopsBurst() { p.start(); assertTrue(p.stop()); assertEquals(16, p.limit); assertFalse(p.stop()) }

    @Test fun noBurstWhenNotAboveSteady() {
        val pik = BurstPolicy(0, 8) { now }
        pik.start(); assertFalse(pik.active); assertEquals(8, pik.limit)
    }

    @Test fun onlyQuarkTuningBursts() {
        assertEquals(0, Tuning.PIKPAK.burst)
        assertEquals(0, Tuning.DEFAULT.burst)
        assertEquals(32, Tuning.QUARK_BURST)
    }
}
