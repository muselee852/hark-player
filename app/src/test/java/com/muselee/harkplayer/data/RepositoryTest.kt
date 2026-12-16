package com.muselee.harkplayer.data

import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

class RepositoryTest {

    @Test
    fun usesXmlParserForType0AndJsonForType1() = runTest {
        val requested = mutableListOf<String>()
        val repo = Repository { url ->
            requested += url
            if (url.contains("xml")) """<rss><list pagecount="1"><video><id>1</id><name>X</name></video></list></rss>"""
            else """{"list":[{"vod_id":2,"vod_name":"J"}]}"""
        }
        val xmlSite = Site("a", "A", 0, "https://h/xml/", true)
        val jsonSite = Site("b", "B", 1, "https://h/json/", true)
        assertEquals("X", repo.list(xmlSite, null, 1).videos.single().name)
        assertEquals("J", repo.list(jsonSite, "5", 2).videos.single().name)
        assertEquals("https://h/json/?ac=detail&pg=2&t=5", requested.last())
    }

    @Test
    fun loadsSubscriptionWithRelativeUrls() = runTest {
        val repo = Repository { """{"sites":[{"key":"k","name":"n","type":1,"api":"./api.php"}]}""" }
        val config = repo.loadSubscription("https://host/dir/a.json")
        assertEquals("https://host/dir/api.php", config.sites.single().api)
    }
}
