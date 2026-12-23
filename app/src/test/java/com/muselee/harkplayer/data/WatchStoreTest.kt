package com.muselee.harkplayer.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class WatchStoreTest {
    @get:Rule val tmp = TemporaryFolder()
    private var clock = 1000L
    private val site = Site("k", "源", 1, "https://cms", true)
    private fun entry(ep: Int, source: String = "线路1") =
        WatchEntry.of(site, Vod("v1", "剧", pic = "p")).copy(sourceName = source, episodeIndex = ep, episodeName = "第${ep + 1}集")

    @Test
    fun keepsPositionForSameEpisodeAndResetsForAnother() {
        val store = WatchStore(tmp.newFile("w.json"), now = { clock++ })
        store.opened(entry(2))
        store.progress(entry(2).key, 60_000, 1_200_000)
        store.opened(entry(2))
        assertEquals(60_000, store.find(entry(2).key)!!.positionMs)
        store.opened(entry(3))
        assertEquals(0, store.find(entry(3).key)!!.positionMs)
        assertEquals(1, store.history.value.size)
    }

    @Test
    fun resumeOnlyForSameEpisodeAndNotNearTheEnd() {
        val e = entry(1).copy(positionMs = 30_000, durationMs = 600_000)
        assertEquals(30_000, WatchStore.resumeMs(e, "线路1", 1))
        assertEquals(0, WatchStore.resumeMs(e, "线路1", 2))
        assertEquals(0, WatchStore.resumeMs(e, "线路2", 1))
        assertEquals(0, WatchStore.resumeMs(e.copy(positionMs = 595_000), "线路1", 1))
    }

    @Test
    fun savesAndReloadsHistoryAndFavourites() {
        val f = tmp.newFile("w2.json")
        val store = WatchStore(f, now = { clock++ })
        store.opened(entry(0))
        assertTrue(store.toggleFavorite(entry(0)))
        val again = WatchStore(f)
        assertEquals("剧", again.history.value.single().name)
        assertTrue(again.isFavorite(entry(0).key))
        assertFalse(again.toggleFavorite(entry(0)))
        assertTrue(again.favorites.value.isEmpty())
    }

    @Test
    fun historyIsCappedNewestFirst() {
        var list = emptyList<WatchEntry>()
        repeat(5) { i -> list = WatchStore.upsert(list, entry(0).copy(vodId = "v$i"), max = 3) }
        assertEquals(listOf("v4", "v3", "v2"), list.map { it.vodId })
    }

    @Test fun episodeLabelNamesBareNumbers() {
        val e = entry(0)
        assertEquals("第1集", e.copy(episodeName = "1").episodeLabel)
        assertEquals("第3集", e.copy(episodeName = "03").episodeLabel)
        assertEquals("第2集", e.copy(episodeName = "", episodeIndex = 1).episodeLabel)
        assertEquals("正片", e.copy(episodeName = "正片").episodeLabel)
    }
}
