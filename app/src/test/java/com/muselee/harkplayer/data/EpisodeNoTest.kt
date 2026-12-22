package com.muselee.harkplayer.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class EpisodeNoTest {
    @Test fun `chinese episode names`() {
        assertEquals(7, EpisodeNo.of("第七集.mp4"))
        assertEquals(12, EpisodeNo.of("第十二集"))
        assertEquals(20, EpisodeNo.of("第二十集.mkv"))
        assertEquals(105, EpisodeNo.of("第105话"))
        assertEquals(3, EpisodeNo.of("今夜情燃 第3集.mp4"))
    }

    @Test fun `ep and sxe and bare numbers`() {
        assertEquals(3, EpisodeNo.of("EP03.mp4"))
        assertEquals(4, EpisodeNo.of("Show.S01E04.1080p.mkv"))
        assertEquals(7, EpisodeNo.of("07.mp4"))
        assertEquals(2, EpisodeNo.of("[02]"))
    }

    @Test fun `ordinary video names are not episodes`() {
        assertNull(EpisodeNo.of("ohhanna-01.mp4"))
        assertNull(EpisodeNo.of("qkrwldnjs614.mp4"))
        assertNull(EpisodeNo.of("2月26日 (1).mp4"))
        assertNull(EpisodeNo.of("spa14020_0.mp4"))
        assertNull(EpisodeNo.of("moem9e9_0.mp4"))
    }

    @Test fun `a folder is numbered only when every item is an episode`() {
        assertEquals(listOf(7, 6, 5), EpisodeNo.all(listOf("第七集.mp4", "第六集.mp4", "第五集.mp4")))
        assertNull(EpisodeNo.all(listOf("第七集.mp4", "imissy0u.mp4")))
        assertNull(EpisodeNo.all(listOf("第一集.mp4")))
        assertNull(EpisodeNo.all(listOf("第一集.mp4", "第1集.mkv")))
    }

    @Test fun videoFileVersusFolder() {
        org.junit.Assert.assertTrue(EpisodeNo.isVideoFile("第一集.mp4", "361MB"))
        org.junit.Assert.assertTrue(EpisodeNo.isVideoFile("Alys", "1.2GB"))
        org.junit.Assert.assertFalse(EpisodeNo.isVideoFile("每日持续更新", "无视频 · 共3项"))
    }
}
