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

    private val repos = mapOf(
        "https://h/store.json" to """{"storeHouse":[{"sourceName":"仓一","sourceUrl":"https://h/urls.json"}]}""",
        "https://h/urls.json" to """{"urls":[{"name":"线路一","url":"https://h/one.json"},{"name":"线路二","url":"https://h/two.json"}]}""",
        "https://h/one.json" to """{"sites":[{"key":"k1","name":"一","type":1,"api":"https://cms/one"}]}""",
        "https://h/two.json" to """{"sites":[{"key":"k2","name":"二","type":1,"api":"https://cms/two"}]}""",
    )

    @Test
    fun multiRepoWithoutRememberedChoiceOnlyOffersChoices() = runTest {
        val (config, failed) = Repository { repos.getValue(it) }.loadSubscriptions("https://h/store.json")
        assertEquals(emptyList<String>(), failed)
        assertEquals(emptyList<Site>(), config.sites)
        assertEquals(listOf("仓一"), config.choices.map { it.name })
    }

    @Test
    fun multiRepoFollowsRememberedChoicesThroughStoreHouseAndUrls() = runTest {
        val picks = mapOf("https://h/store.json" to "https://h/urls.json", "https://h/urls.json" to "https://h/two.json")
        val (config, _) = Repository { repos.getValue(it) }.loadSubscriptions("https://h/store.json") { picks[it] }
        assertEquals(listOf("k2"), config.sites.map { it.key })
        assertEquals(listOf("仓一", "线路一", "线路二"), config.choices.map { it.name })
        assertEquals(listOf("https://h/urls.json", "https://h/two.json"), config.chosen)
    }

    @Test
    fun staleRememberedChoiceIsIgnored() = runTest {
        val (config, _) = Repository { repos.getValue(it) }.loadSubscriptions("https://h/urls.json") { "https://h/gone.json" }
        assertEquals(emptyList<Site>(), config.sites)
        assertEquals(2, config.choices.size)
    }
}
