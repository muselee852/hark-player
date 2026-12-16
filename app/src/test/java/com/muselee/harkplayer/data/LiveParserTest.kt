package com.muselee.harkplayer.data

import org.junit.Assert.assertEquals
import org.junit.Test

class LiveParserTest {

    @Test
    fun parsesM3u() {
        val text = """
            #EXTM3U x-tvg-url="https://epg.example.com"
            #EXTINF:-1 tvg-name="CCTV1" tvg-logo="https://logo/1.png" group-title="央视",CCTV-1 综合
            https://live.example.com/cctv1.m3u8
            #EXTINF:-1 group-title="卫视",湖南卫视
            #EXTVLCOPT:http-user-agent=Foo
            https://live.example.com/hunan.m3u8
            #EXTINF:-1,无分组
            http://live.example.com/x.flv
        """.trimIndent()
        val groups = LiveParser.parse(text)
        assertEquals(listOf("央视", "卫视", "未分组"), groups.map { it.name })
        assertEquals(Channel("CCTV-1 综合", listOf("https://live.example.com/cctv1.m3u8"), "https://logo/1.png"), groups[0].channels[0])
        assertEquals("https://live.example.com/hunan.m3u8", groups[1].channels[0].urls[0])
    }

    @Test
    fun parsesTxtWithGenresAndMergesSameName() {
        val text = """
            央视频道,#genre#
            CCTV1,http://a.example.com/1.m3u8
            CCTV1,http://b.example.com/1.m3u8
            CCTV2,http://a.example.com/2.m3u8#http://c.example.com/2.m3u8

            卫视频道,#genre#
            东方卫视,http://a.example.com/df.m3u8
        """.trimIndent()
        val groups = LiveParser.parse(text)
        assertEquals(listOf("央视频道", "卫视频道"), groups.map { it.name })
        val cctv1 = groups[0].channels[0]
        assertEquals("CCTV1", cctv1.name)
        assertEquals(listOf("http://a.example.com/1.m3u8", "http://b.example.com/1.m3u8"), cctv1.urls)
        assertEquals(2, groups[0].channels[1].urls.size)
        assertEquals(1, groups[1].channels.size)
    }

    @Test
    fun txtWithoutGenrePutsChannelsInDefaultGroup() {
        val groups = LiveParser.parse("频道A,http://a/1\n频道B,http://a/2")
        assertEquals("未分组", groups.single().name)
        assertEquals(2, groups.single().channels.size)
    }
}
