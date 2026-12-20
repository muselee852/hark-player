package com.muselee.harkplayer.download

import com.muselee.harkplayer.player.ParallelProxy
import org.junit.Assert.assertEquals
import org.junit.Test

class TuningTest {
    @Test fun tunerRaisesWhileEachConnectionStillPullsItsShare() {
        val t = ConcurrencyTuner(6, 2, 16)
        assertEquals(6, t.onWindow(10.0, saturated = false)) // not saturated: no change
        assertEquals(7, t.onWindow(10.0, saturated = true))  // 1.67 per connection: best so far
        assertEquals(8, t.onWindow(12.0, saturated = true))
        assertEquals(9, t.onWindow(12.5, saturated = true))  // total barely grew, but each connection still pulls its share
        assertEquals(9, t.onWindow(3.0, saturated = true))   // one slow window: a miss, not the end
        assertEquals(10, t.onWindow(14.0, saturated = true))
        assertEquals(10, t.onWindow(5.0, saturated = true))
        assertEquals(10, t.onWindow(5.0, saturated = true))
        assertEquals(10, t.onWindow(5.0, saturated = true))  // third weak window in a row: stop raising
        assertEquals(10, t.onWindow(100.0, saturated = true))
    }

    @Test fun guoBaoLogNoLongerStopsAtEight() {
        // 12-19 17:59 log: 7 → 5.1 MB/s, 8 → 5.9, then 3.3 / 3.8 / 4.3 MB/s.
        val t = ConcurrencyTuner(6, 2, 16)
        t.onWindow(5.1, true); t.onWindow(5.9, true)
        assertEquals(8, t.onWindow(3.3, true))
        assertEquals(9, t.onWindow(3.8, true))
    }

    @Test fun fixedCountNeverChanges() {
        val t = ConcurrencyTuner(16, 2, 16)
        assertEquals(16, t.onWindow(10.0, saturated = true))
        assertEquals(16, t.onThrottle())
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

    @Test fun pikPakLinksGetSixConnectionsOfTwoMb() {
        // 0.8.43: as the user's old app Panda 1.7.26 (smooth on the same links): 6 connections × 2 MB.
        val t = Tuning.forUrl("https://dl-z01a-0064.mypikpak.com/download/?fid=x", Tuning.DEFAULT)
        assertEquals(6, t.threads)
        assertEquals(6, t.maxThreads)
        assertEquals(2 * Tuning.MB, t.chunk)
        assertEquals(6, Tuning.forUrl("https://vod0001.mypikpak.net/a.mp4", Tuning(16, Tuning.MB, 16)).threads)
        assertEquals(16, Tuning.forUrl("https://video-play.quark.cn/x", Tuning.DEFAULT).threads)
        assertEquals(16, Tuning.forUrl("https://notmypikpak.com/x", Tuning.DEFAULT).threads)
        assertEquals(16, Tuning.forUrl("", Tuning.DEFAULT).threads)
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
