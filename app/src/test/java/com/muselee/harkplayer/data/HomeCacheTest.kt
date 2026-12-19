package com.muselee.harkplayer.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class HomeCacheTest {
    @get:Rule val tmp = TemporaryFolder()

    private val config = SubscriptionConfig(
        sites = listOf(Site("plugin:a", "LTX", Site.PLUGIN, "a", true, from = "x.com"), Site("csp_B", "B", 3, "csp_B", false, ext = "{\"k\":1}", jar = "j.jar")),
        lives = listOf(LiveSource("直播", "http://l")),
        parses = listOf(Parse("p", 1, "http://p", listOf("qq"), mapOf("UA" to "u"))),
        choices = listOf(SubChoice("线路1", "http://c", "http://parent")),
        chosen = listOf("http://c"),
    )

    @Test
    fun subscriptionRoundTripsOnlyForSameText() {
        val cache = HomeCache(tmp.root)
        assertNull(cache.subscription("http://sub"))
        cache.saveSubscription("http://sub", config, listOf("http://bad"))
        assertEquals(config to listOf("http://bad"), cache.subscription("http://sub"))
        assertNull(cache.subscription("http://other"))
    }

    @Test
    fun homeRoundTripsForSameSite() {
        val cache = HomeCache(tmp.root)
        val vod = Vod("1", "片名", pic = "http://i", pluginId = "a", picHeaders = mapOf("Referer" to "r"),
            sources = listOf(PlaySource("线路", listOf(Episode("第1集", "", playId = "p1", format = "mp4")))), nextPage = 2)
        val home = HomeCache.Home("plugin:a", listOf(Category("c1", "电影")),
            mapOf("c1" to listOf(Filter("year", "年份", listOf(FilterValue("2024", "2024")), multi = true))), "c1", listOf(vod), 5, mapOf("offset" to "20"))
        cache.saveHome(home)
        assertEquals(home, cache.home("plugin:a"))
        assertNull(cache.home("plugin:b"))
    }

    @Test
    fun eachSiteKeepsItsOwnHome() {
        val cache = HomeCache(tmp.root)
        val a = HomeCache.Home("plugin:a", emptyList(), emptyMap(), null, listOf(Vod("1", "甲")), 1, emptyMap())
        val b = HomeCache.Home("plugin:b", emptyList(), emptyMap(), null, listOf(Vod("2", "乙")), 1, emptyMap())
        cache.saveHome(a); cache.saveHome(b)
        assertEquals(a, cache.home("plugin:a"))
        assertEquals(b, cache.home("plugin:b"))
    }

    @Test
    fun eachCategoryKeepsItsOwnFirstPage() {
        val cache = HomeCache(tmp.root)
        val movie = HomeCache.Home("plugin:a", emptyList(), emptyMap(), "movie", listOf(Vod("1", "甲")), 3, emptyMap())
        val tv = HomeCache.Home("plugin:a", emptyList(), emptyMap(), "tv", listOf(Vod("2", "乙")), 2, emptyMap())
        cache.saveCategory(movie); cache.saveCategory(tv)
        assertEquals(movie, cache.category("plugin:a", "movie"))
        assertEquals(tv, cache.category("plugin:a", "tv"))
        assertEquals(null, cache.category("plugin:b", "movie"))
    }
}
