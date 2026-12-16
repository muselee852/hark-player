package com.muselee.harkplayer.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class QuarkShareTest {
    @Test
    fun parsesLinkFromPastedMessage() {
        val l = QuarkShare.parseLink("我用夸克网盘分享了「电影」\n链接：https://pan.quark.cn/s/40b884f42410 提取码：Ab12")!!
        assertEquals("40b884f42410", l.pwdId)
        assertEquals("Ab12", l.passcode)
        assertEquals("", QuarkShare.parseLink("https://pan.quark.cn/s/4e80cf73f647#/list/share")!!.passcode)
        assertEquals("x9Yz", QuarkShare.parseLink("https://pan.quark.cn/s/abc?pwd=x9Yz")!!.passcode)
        assertNull(QuarkShare.parseLink("https://example.com/a.mkv"))
    }

    @Test
    fun parsesListingFoldersFirst() {
        val body = """{"status":200,"code":0,"data":{"list":[
            {"fid":"f1","share_fid_token":"t1","file_name":"Movie.2160p.mkv","size":5262588385,"dir":false,"file_type":1},
            {"fid":"d1","share_fid_token":"t2","file_name":"Extras","size":0,"dir":true,"file_type":0},
            {"fid":"f2","share_fid_token":"t3","file_name":"cover.jpg","size":1000,"dir":false}]}}"""
        val files = QuarkShare.parseList(body)
        assertTrue(files[0].isDir)
        val movie = files.first { it.fid == "f1" }
        assertTrue(movie.isVideo)
        assertEquals(5262588385L, movie.size)
        assertFalse(files.first { it.fid == "f2" }.isVideo)
    }

    @Test
    fun parsesTokenPreviewAndErrors() {
        assertEquals("st", QuarkShare.parseToken("""{"code":0,"data":{"stoken":"st","title":"x"}}"""))
        assertEquals("https://dl/x", QuarkShare.parsePreview("""{"code":0,"data":{"download_url":"https://dl/x"}}"""))
        val e = runCatching { QuarkShare.parseToken("""{"status":400,"code":41008,"message":"need pass"}""") }.exceptionOrNull()
        assertEquals("这个分享需要提取码", e?.message)
    }

    @Test
    fun formatsSize() {
        assertEquals("4.9 GB", QuarkShare.formatSize(5262588385L))
    }
}

class QuarkVideoPreviewTest {
    @Test
    fun prefersOriginalThenM3u8() {
        val body = """{"code":0,"data":{"video_list":[{"video_info":{"url":"https://v.quark.cn/a.m3u8"}},
            {"video_info":{"url":"https://dl-c-zb.drive.quark.cn/x"}}]}}"""
        assertEquals("https://dl-c-zb.drive.quark.cn/x", QuarkShare.pickVideoPreview(body))
        assertEquals("https://v.quark.cn/a.m3u8",
            QuarkShare.pickVideoPreview("""{"code":0,"data":{"u":"https://v.quark.cn/a.m3u8","n":"x"}}"""))
    }
}
