package com.muselee.harkplayer.data

import com.muselee.harkplayer.player.ParallelProxy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ParallelProxyTest {
    private val mb = 1L shl 20

    @Test
    fun chunksRampThenFixedAndCoverRange() {
        val chunks = ParallelProxy.planChunks(100, 100 + 40 * mb - 1, 8 * mb).toList()
        assertEquals(100L, chunks.first().first)
        assertEquals(mb - 1, chunks[0].second) // first chunk ends on a 1 MB boundary
        assertEquals(8 * mb, chunks[4].second - chunks[4].first + 1)
        chunks.dropLast(1).forEach { assertEquals(0L, (it.second + 1) % mb) }
        assertEquals(100 + 40 * mb - 1, chunks.last().second)
        chunks.zipWithNext().forEach { (x, y) -> assertEquals(x.second + 1, y.first) }
    }

    @Test
    fun parsesRanges() {
        assertEquals(0L to 999L, ParallelProxy.parseRange(null, 1000))
        assertEquals(500L to 999L, ParallelProxy.parseRange("bytes=500-", 1000))
        assertEquals(10L to 19L, ParallelProxy.parseRange("bytes=10-19", 1000))
        assertEquals(900L to 999L, ParallelProxy.parseRange("bytes=-100", 1000))
        assertEquals(10L to 999L, ParallelProxy.parseRange("bytes=10-5000", 1000))
        assertNull(ParallelProxy.parseRange("bytes=2000-", 1000))
    }
}
