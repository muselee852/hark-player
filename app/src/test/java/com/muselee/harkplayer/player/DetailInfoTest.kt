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
}
