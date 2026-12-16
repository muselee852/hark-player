package com.muselee.harkplayer.data

import com.muselee.harkplayer.download.HlsCache
import com.muselee.harkplayer.ui.SniffActivity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DownloadPartsTest {
    @Test
    fun parsesMediaPlaylistWithKeyAndRelativeUris() {
        val text = """
            #EXTM3U
            #EXT-X-MEDIA-SEQUENCE:5
            #EXT-X-KEY:METHOD=AES-128,URI="key.bin",IV=0x01
            #EXTINF:4.0,
            seg1.ts
            #EXTINF:3.5,
            /abs/seg2.ts
            #EXT-X-ENDLIST
        """.trimIndent()
        val p = HlsCache.parse(text, "https://a.com/v/index.m3u8")
        assertEquals(2, p.segments.size)
        assertEquals(5L, p.mediaSequence)
        assertEquals("https://a.com/v/seg1.ts", p.segments[0].uri)
        assertEquals("https://a.com/abs/seg2.ts", p.segments[1].uri)
        assertEquals("https://a.com/v/key.bin", p.segments[0].keyUri)
        assertEquals("0x01", p.segments[0].iv)
        assertEquals(3.5, p.segments[1].duration, 0.001)
    }

    @Test
    fun parsesMasterPlaylist() {
        val text = "#EXTM3U\n#EXT-X-STREAM-INF:BANDWIDTH=800000\nlow.m3u8\n#EXT-X-STREAM-INF:BANDWIDTH=5000000,RESOLUTION=3840x2160\nhigh/index.m3u8\n"
        val p = HlsCache.parse(text, "https://a.com/master.m3u8")
        assertTrue(p.segments.isEmpty())
        assertEquals("https://a.com/high/index.m3u8", p.variants.maxBy { it.first }.second)
    }

    @Test
    fun pikpakLinks() {
        val l = PikPak.parseLink("看这个 https://mypikpak.com/s/VOabc123/VOdir9 提取码：ab12")!!
        assertEquals("VOabc123", l.shareId)
        assertEquals("VOdir9", l.parentId)
        assertEquals("ab12", l.passCode)
        assertNull(PikPak.parseLink("https://example.com"))
        assertTrue(PikPak.isMagnet(" magnet:?xt=urn:btih:abc"))
    }

    @Test
    fun captchaSignIsVersionedMd5Chain() {
        val s = PikPak.captchaSign("device", "1700000000000")
        assertTrue(s.startsWith("1."))
        assertEquals(34, s.length)
        assertEquals(s, PikPak.captchaSign("device", "1700000000000"))
    }

    @Test
    fun sniffKeepsVideosAndSkipsSegments() {
        assertTrue(SniffActivity.isVideo("https://x.com/a/index.m3u8?t=1"))
        assertTrue(SniffActivity.isVideo("https://x.com/movie.mp4"))
        assertTrue(SniffActivity.isVideo("https://x.com/play?mime=video/mp4&id=3"))
        assertFalse(SniffActivity.isVideo("https://x.com/seg001.ts"))
        assertFalse(SniffActivity.isVideo("https://x.com/logo.png"))
    }
}
