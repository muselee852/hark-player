package com.muselee.harkplayer.player

import com.muselee.harkplayer.player.MpvOptions.SubTrack
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class MpvSubtitleTest {
    @Test fun untaggedChineseTitleBeatsTaggedEnglish() {
        val t = listOf(SubTrack("1", "eng", "English", true), SubTrack("2", "", "简体中文", false))
        assertEquals("2", MpvOptions.chineseSubToSelect(t))
    }

    @Test fun keepsWhenChineseAlreadySelected() {
        assertNull(MpvOptions.chineseSubToSelect(listOf(SubTrack("1", "chi", "", true), SubTrack("2", "eng", "", false))))
    }

    @Test fun keepsWhenNoChineseTrack() {
        assertNull(MpvOptions.chineseSubToSelect(listOf(SubTrack("1", "eng", "English", true), SubTrack("2", "jpn", "", false))))
    }

    @Test fun languageTagWinsOverTitle() {
        val t = listOf(SubTrack("1", "eng", "", true), SubTrack("2", "", "中英双语", false), SubTrack("3", "zh-Hans", "", false))
        assertEquals("3", MpvOptions.chineseSubToSelect(t))
    }
}
