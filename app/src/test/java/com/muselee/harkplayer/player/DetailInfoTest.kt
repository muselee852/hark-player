package com.muselee.harkplayer.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class DetailInfoTest {
    @Test fun startsAtLastWatchedLineAndEpisode() {
        assertEquals(1 to 4, DetailInfo.startPick(listOf("A", "B"), listOf(10, 10), "B", 4))
    }

    @Test fun startsAtFirstEpisodeWhenNeverWatched() {
        assertEquals(0 to 0, DetailInfo.startPick(listOf("A", "B"), listOf(10, 10), null, null))
    }

    @Test fun lastLineGoneFallsBackToFirstLine() {
        assertEquals(0 to 0, DetailInfo.startPick(listOf("A", "B"), listOf(10, 10), "C", 7))
    }

    @Test fun episodeBeyondListIsClamped() {
        assertEquals(0 to 2, DetailInfo.startPick(listOf("A"), listOf(3), "A", 9))
        assertEquals(0 to 0, DetailInfo.startPick(listOf("A"), listOf(3), "A", -2))
    }

    @Test fun emptyLinesAreSkipped() {
        assertEquals(1 to 0, DetailInfo.startPick(listOf("A", "B"), listOf(0, 5), "A", 3))
        assertNull(DetailInfo.startPick(listOf("A"), listOf(0), null, null))
        assertNull(DetailInfo.startPick(emptyList(), emptyList(), null, null))
    }

    @Test fun metaLineJoinsNonBlankParts() {
        assertEquals("剧情 · 2026 · 大陆 · 30集 · 更新至5集", DetailInfo.metaLine(listOf("剧情", "2026", "大陆"), 30, "更新至5集"))
        assertEquals("电影 · 2024", DetailInfo.metaLine(listOf("电影", "", "2024", " "), 1, ""))
        assertEquals("2024", DetailInfo.metaLine(listOf("2024"), 0, "2024"))
    }

    @Test fun introDropsHtml() {
        assertEquals("第一行 好看", DetailInfo.cleanIntro("<p>第一行&nbsp;&nbsp;<b>好看</b></p>"))
    }

    @Test fun infoLineShowsEachFactOnce() {
        // 12-19 recording: "1080P 2.9GB" printed under the title, in 备注 and again; "64MB" / "6集" / "漫画 共6集" repeated.
        assertEquals("1080P 2.9GB · 电影 · 2026", DetailInfo.infoLine("1080P 2.9GB", listOf("电影", "2026"), 1, "1080P 2.9GB", ""))
        assertEquals("64MB · 6集 · 12个文件 · 漫画 共6集",
            DetailInfo.infoLine("64MB", emptyList(), 6, "6集 · 12个文件", "漫画 共6集"))
        // A real 简介 stays in its own block, not in the grey line.
        assertEquals("4K", DetailInfo.infoLine("4K", emptyList(), 1, "", "一个关于小偷在纽约最后一次作案的故事，节奏紧凑。"))
    }

    @Test fun infoLineDropsCountWhenRemarksSayIt() {
        // 12-23 apksim run, 红果短剧: "1000集 · 全1000集 · 8021万热度".
        assertEquals("全1000集 · 8021万热度", DetailInfo.infoLine("", emptyList(), 1000, "全1000集 · 8021万热度", ""))
        assertEquals("共 6 集", DetailInfo.infoLine("", emptyList(), 6, "共 6 集", ""))
        assertEquals("12集 · 全10集", DetailInfo.infoLine("", emptyList(), 12, "全10集", ""))
    }
}
