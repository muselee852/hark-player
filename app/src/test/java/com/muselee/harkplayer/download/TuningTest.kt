package com.muselee.harkplayer.download

import com.muselee.harkplayer.player.ParallelProxy
import org.junit.Assert.assertEquals
import org.junit.Test

class TuningTest {
    @Test fun tunerRaisesWhileFasterThenStops() {
        val t = ConcurrencyTuner(6, 2, 16)
        assertEquals(6, t.onWindow(10.0, saturated = false)) // not saturated: no change
        assertEquals(7, t.onWindow(10.0, saturated = true))
        assertEquals(8, t.onWindow(12.0, saturated = true))
        assertEquals(8, t.onWindow(12.5, saturated = true)) // < 8 % faster: one miss
        assertEquals(8, t.onWindow(3.0, saturated = true))  // a slow window is noise, not the end
        assertEquals(9, t.onWindow(14.0, saturated = true)) // faster than the best so far: raise again
        assertEquals(9, t.onWindow(14.0, saturated = true))
        assertEquals(9, t.onWindow(14.0, saturated = true))
        assertEquals(9, t.onWindow(14.0, saturated = true)) // third miss in a row: stop raising
        assertEquals(9, t.onWindow(100.0, saturated = true))
    }

    @Test fun throttleLowersAndStopsRaising() {
        val t = ConcurrencyTuner(3, 2, 16)
        assertEquals(2, t.onThrottle())
        assertEquals(2, t.onThrottle()) // never below min
        assertEquals(2, t.onWindow(10.0, saturated = true))
    }

    @Test fun tuningClamps() {
        val t = Tuning.of(threads = 50, chunkMb = 0, maxThreads = 1)
        assertEquals(32, t.threads)
        assertEquals(Tuning.MB, t.chunk)
        assertEquals(32, t.maxThreads)
    }

    @Test fun tempFilesSplit() {
        val (q, p) = TempFiles.split(listOf(TempFiles.quarkId("a"), "p1", TempFiles.quarkId("b")))
        assertEquals(listOf("a", "b"), q)
        assertEquals(listOf("p1"), p)
    }

    @Test fun chunks16MbRampThenFixedAndAligned() {
        val mb = Tuning.MB
        val chunks = ParallelProxy.planChunks(0, 60 * mb - 1, 16 * mb).toList()
        assertEquals(listOf(1L, 2L, 4L, 16L, 16L, 16L, 5L), chunks.map { (it.second - it.first + 1) / mb })
        chunks.zipWithNext().forEach { (x, y) -> assertEquals(x.second + 1, y.first) }
        chunks.forEach { assertEquals(0L, (it.second + 1) % mb) }
    }
}
