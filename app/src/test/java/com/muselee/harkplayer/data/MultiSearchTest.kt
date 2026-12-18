package com.muselee.harkplayer.data

import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.atomic.AtomicInteger

class MultiSearchTest {
    private fun s(key: String) = Site(key, key, 1, "https://cms/$key", true)

    @Test
    fun limitsConcurrencyAndIsolatesSlowAndBrokenSites() = runTest {
        val running = AtomicInteger(); val peak = AtomicInteger()
        val sites = (1..8).map { s("s$it") } + s("slow") + s("bad")
        val results = MultiSearch(concurrency = 3, timeoutMs = 1_000).run(sites, "k") { site, _ ->
            peak.accumulateAndGet(running.incrementAndGet(), ::maxOf)
            try {
                when (site.key) {
                    "slow" -> { delay(5_000); VodPage(emptyList(), emptyList(), 1) }
                    "bad" -> error("boom")
                    else -> { delay(100); VodPage(emptyList(), listOf(Vod(site.key, "片")), 1) }
                }
            } finally { running.decrementAndGet() }
        }.toList()
        assertEquals(10, results.size)
        assertTrue(peak.get() <= 3)
        assertEquals("超时", results.single { it.site.key == "slow" }.error)
        assertEquals("boom", results.single { it.site.key == "bad" }.error)
        assertEquals(8, results.count { it.videos.size == 1 })
    }

    @Test
    fun sameTitleIgnoresPunctuationCaseAndSuffix() {
        assertTrue(MultiSearch.sameTitle("庆余年 第二季", "庆余年第二季"))
        assertTrue(MultiSearch.sameTitle("Friends", "friends S01"))
        assertFalse(MultiSearch.sameTitle("庆余年", "长相思"))
        assertFalse(MultiSearch.sameTitle("", "x"))
    }
}
