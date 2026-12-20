package com.muselee.harkplayer.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test

class PikPakNodesTest {
    private val url = "https://dl-z01a-0063.mypikpak.com/download/?fid=abc&x_limited=0&sign=xyz"

    @Before fun reset() = PikPakNodes.resetForTest()

    @Test fun parsesEdgeNode() {
        val n = PikPakNodes.parse(url)!!
        assertEquals("dl-z01a", n.family); assertEquals(63, n.number); assertEquals("dl-z01a-0063.mypikpak.com", n.host)
    }

    @Test fun rejectsArchiveAndOtherHosts() {
        assertNull(PikPakNodes.parse("https://dl-a10b-0063.mypikpak.com/download/?a=1"))
        assertNull(PikPakNodes.parse("https://api-drive.mypikpak.com/drive/v1/files"))
        assertNull(PikPakNodes.parse("https://dl-z01a-0063.example.com/x"))
        assertNull(PikPakNodes.parse("https://dl-z01a-0063.mypikpak.com:8443/x"))
    }

    @Test fun rewriteKeepsPathAndSignature() {
        val to = PikPakNodes.parse(url)!!.copy(number = 52)
        assertEquals("https://dl-z01a-0052.mypikpak.com/download/?fid=abc&x_limited=0&sign=xyz", PikPakNodes.rewrite(url, to))
    }

    @Test fun limitMark() {
        assertEquals("x_limited=0", PikPakNodes.limitMark(url))
        assertEquals("", PikPakNodes.limitMark("https://dl-z01a-0063.mypikpak.com/download/?fid=abc"))
    }

    @Test fun triesLearnedNodeFirstThenSeeds() {
        val cur = PikPakNodes.parse(url)!!
        PikPakNodes.learn(cur); PikPakNodes.learn(cur.copy(number = 52))
        assertEquals(52, PikPakNodes.next(cur, 100.0)!!.number)
        PikPakNodes.record(cur.copy(number = 52).host, 50.0)
        assertEquals(41, PikPakNodes.next(cur, 100.0)!!.number)
    }

    @Test fun afterExploringPicksFastestOnlyIfBetter() {
        val cur = PikPakNodes.parse(url)!!
        PikPakNodes.record(cur.copy(number = 41).host, 300.0)
        PikPakNodes.record(cur.copy(number = 42).host, 900.0)
        PikPakNodes.record(cur.copy(number = 43).host, 200.0)
        assertEquals(42, PikPakNodes.next(cur, 500.0)!!.number)
        assertNull(PikPakNodes.next(cur, 1000.0))
    }

    @Test fun medianIgnoresOneLuckyBurst() {
        listOf(100.0, 120.0, 5000.0).forEach { PikPakNodes.record("h", it) }
        assertNotNull(PikPakNodes.median("h")); assertEquals(120.0, PikPakNodes.median("h")!!, 0.0)
    }
}
