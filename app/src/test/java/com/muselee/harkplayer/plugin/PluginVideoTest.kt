package com.muselee.harkplayer.plugin

import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PluginVideoTest {
    private fun o(s: String) = PluginFormat.json.parseToJsonElement(s) as JsonObject

    @Test fun pageMapsItemsAndHasMore() {
        val p = PluginVideo.page(o("""{"items":[{"id":"a","title":"A","cover":"https://i.example.com/a.jpg","coverHeaders":{"Referer":"https://r/"},"remarks":"4K"},
            {"id":"","title":"no id"},{"id":"b"}],"page":2,"hasMore":true}"""), "p1", 2)
        assertEquals(listOf("a"), p.videos.map { it.id })
        val v = p.videos[0]
        assertEquals("A", v.name); assertEquals("4K", v.remarks); assertEquals("p1", v.pluginId)
        assertEquals("https://r/", v.picHeaders["Referer"])
        assertEquals(3, p.pageCount)
        assertEquals(2, PluginVideo.page(o("""{"items":[{"id":"a","title":"A"}],"hasMore":false}"""), "p1", 2).pageCount)
    }

    @Test fun homeKeepsCategories() {
        val p = PluginVideo.page(o("""{"categories":[{"id":"m","name":"电影"},{"id":"","name":"x"}],"items":[]}"""), "p1", 1)
        assertEquals(listOf("m"), p.categories.map { it.id })
    }

    @Test fun detailLinesBecomePluginEpisodes() {
        val v = PluginVideo.detail(o("""{"title":"T","cover":"https://i/c.jpg","desc":"D",
            "lines":[{"name":"线路1","episodes":[{"id":"e1","name":"第1集"},{"id":"e2"}]},{"name":"空","episodes":[]}]}"""), "p1", "id1", "video")
        assertEquals("T", v.name); assertEquals("D", v.content)
        assertEquals(1, v.sources.size)
        assertEquals("线路1", v.sources[0].name)
        assertEquals(listOf("e1", "e2"), v.sources[0].episodes.map { it.playId })
        assertEquals("第2集", v.sources[0].episodes[1].name)
    }

    @Test fun detailKeepsTheTappedEpisode() {
        val v = PluginVideo.detail(o("""{"title":"第六集.mp4","lines":[{"name":"PikPak","episodes":[{"id":"video:a","name":"第七集.mp4"},
            {"id":"video:b","name":"第六集.mp4"}]}],"currentEpisodeId":"video:b"}"""), "p1", "id1", "video")
        assertEquals("video:b", v.currentEpisodeId)
        assertEquals(1, v.sources[0].episodes.indexOfFirst { it.playId == v.currentEpisodeId })
    }

    @Test fun streamSizeIsKeptWhenGiven() {
        assertEquals(319077094L, PluginVideo.streams(o("""{"url":"https://v/a.mp4","size":319077094}"""))[0].size)
        assertEquals(-1L, PluginVideo.streams(o("""{"url":"https://v/a.mp4"}"""))[0].size)
    }

    @Test fun detailBlocksAreShown() {
        val v = PluginVideo.detail(o("""{"title":"T","blocks":[{"type":"text","text":"正文"},{"type":"image","url":"https://i/1.jpg"},
            {"type":"video","url":"https://v/1.mkv","format":"mkv","caption":"正片","headers":{"User-Agent":"UA"}},{"type":"weird"}]}"""), "p1", "id1", "video")
        assertTrue(v.content.contains("正文"))
        assertEquals(listOf("https://i/1.jpg"), v.images)
        val ep = v.sources.single().episodes.single()
        assertEquals("https://v/1.mkv", ep.url); assertEquals("mkv", ep.format); assertNull(ep.playId); assertEquals("UA", ep.headers["User-Agent"])
    }

    @Test fun listModeDetailHasChildrenAndNextPage() {
        val v = PluginVideo.detail(o("""{"title":"合集","mode":"list","items":[{"id":"c1","title":"C1"}],"hasMore":true,"nextCursor":"cur"}"""), "p1", "id1", "video", page = 1)
        assertEquals(listOf("c1"), v.children.map { it.id })
        assertEquals(2, v.nextPage); assertEquals("cur", v.nextCursor)
        assertNull(PluginVideo.detail(o("""{"mode":"list","items":[{"id":"c1","title":"C1"}]}"""), "p1", "id1", "video").nextPage)
    }

    @Test fun liveDetailWithoutEpisodesPlaysTheItem() {
        val v = PluginVideo.detail(o("""{"title":"CCTV"}"""), "p1", "ch1", "live")
        assertEquals("ch1", v.sources.single().episodes.single().playId)
    }

    @Test fun streamsFromPlay() {
        val s = PluginVideo.streams(o("""{"streams":[{"name":"1080P","url":"https://v/x/index.m3u8","headers":{"Referer":"https://r/"},"proxy":{"stripFakeHeader":"auto"}},
            {"url":"ftp://bad"}],"subtitles":[{"url":"https://s/a.vtt"}]}"""))
        assertEquals(1, s.size)
        assertEquals("hls", s[0].format); assertEquals("https://r/", s[0].headers["Referer"])
        assertEquals(listOf("proxy"), s[0].unsupported)
        val single = PluginVideo.streams(o("""{"url":"https://v/a.mp4"}"""))
        assertEquals("mp4", single.single().format)
    }

    @Test fun streamKeyIsRead() {
        // 12-23: 红果短剧 play() gives {url, format:"mp4", key:<32 hex>}; the key was ignored and the encrypted file played as garbage.
        val s = PluginVideo.streams(o("""{"streams":[{"url":"https://v/a","format":"mp4","key":"0123456789ABCDEF0123456789abcdef"}]}""")).single()
        assertEquals("0123456789abcdef0123456789abcdef", s.key)
        assertEquals(emptyList<String>(), s.unsupported)
        val bad = PluginVideo.streams(o("""{"url":"https://v/a","key":{"type":"aes"}}""")).single()
        assertEquals("", bad.key); assertEquals(listOf("key"), bad.unsupported)
    }
}
