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
        assertFalse("jar spider sites are not supported", config.sites[2].supported)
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
}
