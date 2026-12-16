package com.muselee.harkplayer.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MacCmsParserTest {

    private val listJson = """
        {"code":1,"page":1,"pagecount":5,"total":100,
         "class":[{"type_id":1,"type_name":"电影"},{"type_id":2,"type_name":"连续剧"}],
         "list":[{"vod_id":10,"vod_name":"示例影片","vod_pic":"https://img.example.com/a.jpg","vod_remarks":"HD",
                  "vod_play_from":"m3u8§§§mp4",
                  "vod_play_url":"第1集§https://v.example.com/1.m3u8#第2集§https://v.example.com/2.m3u8§§§正片§https://v.example.com/full.mp4"}]}
    """.trimIndent().replace("§", "$")

    @Test
    fun parsesCategories() {
        val page = MacCmsParser.parseJson(listJson)
        assertEquals(listOf(Category("1", "电影"), Category("2", "连续剧")), page.categories)
        assertEquals(5, page.pageCount)
    }

    @Test
    fun parsesVideosAndPlaySources() {
        val vod = MacCmsParser.parseJson(listJson).videos.single()
        assertEquals("10", vod.id)
        assertEquals("示例影片", vod.name)
        assertEquals("HD", vod.remarks)
        assertEquals(2, vod.sources.size)
        assertEquals("m3u8", vod.sources[0].name)
        assertEquals(Episode("第1集", "https://v.example.com/1.m3u8"), vod.sources[0].episodes[0])
        assertEquals(2, vod.sources[0].episodes.size)
        assertEquals(Episode("正片", "https://v.example.com/full.mp4"), vod.sources[1].episodes.single())
    }

    @Test
    fun episodeWithoutNameUsesIndex() {
        val sources = MacCmsParser.parsePlay("线路", "https://v.example.com/a.m3u8#https://v.example.com/b.m3u8")
        assertEquals("第1集", sources.single().episodes[0].name)
        assertEquals("https://v.example.com/b.m3u8", sources.single().episodes[1].url)
    }

    @Test
    fun handlesNumbersAsStrings() {
        val json = """{"page":"2","pagecount":"9","list":[{"vod_id":"7","vod_name":"x"}]}"""
        val page = MacCmsParser.parseJson(json)
        assertEquals(9, page.pageCount)
        assertEquals("7", page.videos.single().id)
        assertTrue(page.videos.single().sources.isEmpty())
    }

    @Test
    fun parsesXmlApi() {
        val xml = """
            <?xml version="1.0" encoding="utf-8"?>
            <rss version="5.1">
              <list page="1" pagecount="3" pagesize="20" recordcount="60">
                <video>
                  <id>5</id><name><![CDATA[XML影片]]></name><pic>https://img.example.com/x.jpg</pic><note><![CDATA[更新至2集]]></note>
                  <dl><dd flag="ckm3u8"><![CDATA[第1集${'$'}https://v.example.com/x1.m3u8#第2集${'$'}https://v.example.com/x2.m3u8]]></dd></dl>
                </video>
              </list>
              <class><ty id="1">电影</ty><ty id="2">综艺</ty></class>
            </rss>
        """.trimIndent()
        val page = MacCmsParser.parseXml(xml)
        assertEquals(3, page.pageCount)
        assertEquals(listOf(Category("1", "电影"), Category("2", "综艺")), page.categories)
        val vod = page.videos.single()
        assertEquals("XML影片", vod.name)
        assertEquals("更新至2集", vod.remarks)
        assertEquals("ckm3u8", vod.sources.single().name)
        assertEquals(2, vod.sources.single().episodes.size)
    }

    @Test
    fun buildsApiUrls() {
        val api = "https://cms.example.com/api.php/provide/vod/"
        assertEquals("https://cms.example.com/api.php/provide/vod/?ac=detail&pg=2&t=3", MacCmsApi.listUrl(api, "3", 2))
        assertEquals("https://cms.example.com/api.php/provide/vod/?ac=detail&pg=1", MacCmsApi.listUrl(api, null, 1))
        assertEquals("https://cms.example.com/api.php/provide/vod/?ac=list", MacCmsApi.classUrl(api))
        assertEquals("https://x.com/api?x=1&ac=detail&wd=%E4%BD%A0%E5%A5%BD", MacCmsApi.searchUrl("https://x.com/api?x=1", "你好"))
    }
}
