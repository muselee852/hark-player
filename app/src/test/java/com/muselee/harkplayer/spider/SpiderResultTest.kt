package com.muselee.harkplayer.spider

import com.muselee.harkplayer.data.Parse
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SpiderResultTest {
    @Test
    fun pageWithoutPagecountKeepsPagingWhileItemsCome() {
        assertEquals(3, SpiderResult.page("""{"list":[{"vod_id":"1","vod_name":"A"}]}""", 2).pageCount)
        assertEquals(2, SpiderResult.page("""{"list":[]}""", 2).pageCount)
        assertEquals(9, SpiderResult.page("""{"pagecount":"9","list":[]}""", 2).pageCount)
        assertEquals(0, SpiderResult.page("", 1).videos.size)
    }

    @Test
    fun detailReadsPlayLines() {
        val v = SpiderResult.detail("""{"list":[{"vod_id":"7","vod_name":"N","vod_play_from":"a$$${'$'}b","vod_play_url":"第1集${'$'}id1#第2集${'$'}id2$$${'$'}正片${'$'}id3"}]}""")!!
        assertEquals(listOf("a", "b"), v.sources.map { it.name })
        assertEquals("id2", v.sources[0].episodes[1].url)
        assertNull(SpiderResult.detail(""))
    }

    @Test(expected = SpiderException::class)
    fun nonJsonIsAnError() { SpiderResult.page("<html>", 1) }

    private val parses = listOf(
        Parse("J1", 1, "https://jx1/?url=", listOf("qq")),
        Parse("W", 0, "https://web/?v="),
        Parse("J2", 1, "https://jx2/?url=", listOf("youku")))
    private val base = "http://127.0.0.1:9978/proxy"

    @Test
    fun directWithPlayUrlPrefixAndHeaderAsJsonText() {
        val t = PlayResolver.decide("""{"parse":0,"playUrl":"https://cdn/","url":"a.m3u8","header":"{\"Referer\":\"https://r/\"}"}""", "f", parses, base)
        assertEquals(PlayTarget.Direct("https://cdn/a.m3u8", mapOf("Referer" to "https://r/")), t)
    }

    @Test
    fun proxySchemeGoesToLocalProxy() {
        assertEquals(PlayTarget.Direct("$base?do=js&url=x", emptyMap()), PlayResolver.decide("""{"url":"proxy://do=js&url=x"}""", "f", parses, base))
    }

    @Test
    fun jxUsesParsesForTheFlag() {
        val t = PlayResolver.decide("""{"jx":1,"url":"https://v.qq.com/x/1.html"}""", "qq", parses, base) as PlayTarget.Parsed
        assertEquals(listOf("J1", "W"), t.parses.map { it.name })
        assertEquals("https://v.qq.com/x/1.html", t.target)
    }

    @Test
    fun parseOneWithJsonPlayUrlOrWebPlayUrl() {
        val j = PlayResolver.decide("""{"parse":1,"playUrl":"json:https://api/?url=","url":"https://v/1.html"}""", "x", parses, base) as PlayTarget.Parsed
        assertEquals("https://api/?url=", j.parses.single().url)
        assertEquals(PlayTarget.Sniff("https://web2/?u=https://v/1.html", emptyMap()),
            PlayResolver.decide("""{"parse":1,"playUrl":"https://web2/?u=","url":"https://v/1.html"}""", "x", parses, base))
    }

    @Test
    fun parseOneOnAMediaUrlPlaysIt() {
        assertEquals(PlayTarget.Direct("https://v/1.mp4", emptyMap()), PlayResolver.decide("""{"parse":1,"url":"https://v/1.mp4"}""", "x", parses, base))
    }

    @Test(expected = SpiderException::class)
    fun emptyUrlIsAnError() { PlayResolver.decide("""{"parse":0,"url":""}""", "x", parses, base) }

    @Test
    fun parseApiResultReadsUrlFromRootOrData() {
        assertEquals("https://a/1.m3u8" to emptyMap<String, String>(), PlayResolver.parseApiResult("""{"code":200,"url":"https://a/1.m3u8"}"""))
        assertEquals("https://b/2.mp4" to mapOf("User-Agent" to "UA"), PlayResolver.parseApiResult("""{"data":{"url":"https://b/2.mp4"},"header":{"User-Agent":"UA"}}"""))
        assertNull(PlayResolver.parseApiResult("""{"code":404,"msg":"解析失败"}"""))
    }

    @Test
    fun vipFlagsAreTheUnionOfParseFlags() = assertEquals(listOf("qq", "youku"), PlayResolver.vipFlags(parses))
}
