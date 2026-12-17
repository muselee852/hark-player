package com.muselee.harkplayer.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Base64

class SubscriptionParserTest {

    private val sample = """
        // TVBox style config, comments are allowed
        {
          "spider": "./a.jar",
          "sites": [
            {"key": "cms1", "name": "资源一", "type": 1, "api": "https://cms.example.com/api.php/provide/vod/", "searchable": 1},
            {"key": "xml1", "name": "资源二", "type": 0, "api": "http://x.example.com/api.php/provide/vod/at/xml/"},
            {"key": "jar1", "name": "爬虫", "type": 3, "api": "csp_Demo"}
          ],
          "lives": [
            {"name": "直播", "url": "https://live.example.com/tv.m3u"}
          ]
        }
    """.trimIndent()

    @Test
    fun parsesSitesAndLives() {
        val config = SubscriptionParser.parse(sample, baseUrl = "https://example.com/config.json")
        assertEquals(3, config.sites.size)
        assertEquals("资源一", config.sites[0].name)
        assertEquals(1, config.sites[0].type)
        assertTrue(config.sites[0].supported)
        assertTrue(config.sites[0].searchable)
        assertTrue(config.sites[1].supported)
        assertTrue("csp_ sites run from the config's spider jar", config.sites[2].supported)
        assertEquals("csp_Demo", config.sites[2].api)
        assertEquals("https://example.com/a.jar", config.sites[2].jar)
        assertEquals(1, config.lives.size)
        assertEquals("https://live.example.com/tv.m3u", config.lives[0].url)
    }

    @Test
    fun keepsDoubleSlashInsideStrings() {
        val config = SubscriptionParser.parse(sample, baseUrl = null)
        assertEquals("https://cms.example.com/api.php/provide/vod/", config.sites[0].api)
    }

    @Test
    fun decodesBase64Config() {
        val encoded = Base64.getEncoder().encodeToString(sample.toByteArray())
        val config = SubscriptionParser.parse(encoded, baseUrl = null)
        assertEquals(3, config.sites.size)
    }

    @Test
    fun decodesBase64AfterDoubleStarMarker() {
        val encoded = "garbagebytes**" + Base64.getEncoder().encodeToString(sample.toByteArray())
        val config = SubscriptionParser.parse(encoded, baseUrl = null)
        assertEquals(3, config.sites.size)
    }

    @Test
    fun resolvesRelativeLiveUrl() {
        val text = """{"sites":[],"lives":[{"name":"本地","url":"./live.txt"}]}"""
        val config = SubscriptionParser.parse(text, baseUrl = "https://example.com/dir/config.json")
        assertEquals("https://example.com/dir/live.txt", config.lives[0].url)
    }

    @Test
    fun readsOldStyleLiveChannelsWithProxyUrl() {
        val text = """{"sites":[],"lives":[{"group":"redirect","channels":[{"name":"live","urls":["proxy://do=live&type=txt&ext=aHR0cHM6Ly9leGFtcGxlLmNvbS90di50eHQ="]}]}]}"""
        val config = SubscriptionParser.parse(text, baseUrl = null)
        assertEquals("https://example.com/tv.txt", config.lives[0].url)
    }

    @Test(expected = SubscriptionException::class)
    fun rejectsNonJson() {
        SubscriptionParser.parse("<html>not a config</html>", baseUrl = null)
    }

    @Test
    fun readsType3JsSpiderWithObjectExt() {
        val text = """{"sites":[
            {"key":"drpy","name":"D","type":3,"api":"./lib/drpy2.min.js","ext":"./js/site.js"},
            {"key":"cat","name":"C","type":3,"api":"https://h/cat.js","ext":{"box":"x","n":1}},
            {"key":"py","name":"P","type":3,"api":"https://h/spider.py"}]}"""
        val sites = SubscriptionParser.parse(text, baseUrl = "https://example.com/dir/config.json").sites
        assertEquals("https://example.com/dir/lib/drpy2.min.js", sites[0].api)
        assertEquals("https://example.com/dir/js/site.js", sites[0].ext)
        assertTrue(sites[0].isJsSpider && sites[0].supported)
        assertEquals("""{"box":"x","n":1}""", sites[1].ext)
        assertFalse(sites[2].supported)
        assertEquals("Python 爬虫本 App 不支持", sites[2].unsupportedReason)
    }

    @Test
    fun keepsMd5SuffixAndImgPrefixOfJarAndLetsSiteJarWin() {
        val text = """{"spider":"img+./x.png;md5;abc123","sites":[
            {"key":"a","name":"A","type":3,"api":"csp_A"},
            {"key":"b","name":"B","type":3,"api":"csp_B","jar":"https://j/b.jar;md5;ff"},
            {"key":"c","name":"C","type":3,"api":"csp_C","jar":""}]}"""
        val sites = SubscriptionParser.parse(text, baseUrl = "https://example.com/dir/c.json").sites
        assertEquals("img+https://example.com/dir/x.png;md5;abc123", sites[0].jar)
        assertEquals("https://j/b.jar;md5;ff", sites[1].jar)
        assertEquals("img+https://example.com/dir/x.png;md5;abc123", sites[2].jar)
    }

    @Test
    fun jarSiteWithoutAnyJarIsUnsupported() {
        val site = SubscriptionParser.parse("""{"sites":[{"key":"a","name":"A","type":3,"api":"csp_A"}]}""", null).sites.single()
        assertFalse(site.supported)
        assertEquals("没有 spider jar", site.unsupportedReason)
    }

    @Test
    fun readsParses() {
        val text = """{"sites":[],"parses":[
            {"name":"Json","type":1,"url":"https://jx.example.com/?url=","ext":{"flag":["qq","iqiyi"],"header":{"User-Agent":"UA"}}},
            {"name":"Web","type":0,"url":"https://web.example.com/?v="}]}"""
        val p = SubscriptionParser.parse(text, null).parses
        assertEquals(2, p.size)
        assertEquals(Parse("Json", 1, "https://jx.example.com/?url=", listOf("qq", "iqiyi"), mapOf("User-Agent" to "UA")), p[0])
        assertEquals(0, p[1].type)
    }

    @Test
    fun readsMultiRepoUrlsAndStoreHouse() {
        val urls = SubscriptionParser.parse("""{"urls":[{"name":"线路一","url":"./one.json"},{"url":"https://h/two.json"}]}""", "https://h/dir/m.json")
        assertTrue(urls.sites.isEmpty())
        assertEquals(listOf(SubChoice("线路一", "https://h/dir/one.json", "https://h/dir/m.json"), SubChoice("https://h/two.json", "https://h/two.json", "https://h/dir/m.json")), urls.choices)
        val store = SubscriptionParser.parse("""{"storeHouse":[{"sourceName":"仓一","sourceUrl":"https://h/repo.json"}]}""", "https://h/s.json")
        assertEquals(listOf(SubChoice("仓一", "https://h/repo.json", "https://h/s.json")), store.choices)
    }
}
