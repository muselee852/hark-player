package com.muselee.harkplayer.data

import com.muselee.harkplayer.player.MpvOptions
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MpvOptionsTest {
    @Test
    fun usesHardwareDecodingAndBigCache() {
        val opts = MpvOptions.base("/data").toMap()
        assertTrue(opts.getValue("hwdec").startsWith("mediacodec"))
        assertTrue(opts.getValue("hwdec-codecs").contains("hevc"))
        assertEquals("yes", opts["cache"])
        assertEquals("/data", opts["config-dir"])
    }

    @Test
    fun heavyVideoGoesStraightToScreenUnlessAPictureSubtitleIsShown() {
        assertTrue(MpvOptions.wantsDirect(3840, 50.0, "", pictureSubtitle = false))      // 4K 50 fps
        assertTrue(MpvOptions.wantsDirect(3840, 23.976, "pq", pictureSubtitle = false))  // HDR10
        assertTrue(MpvOptions.wantsDirect(1920, 25.0, "hlg", pictureSubtitle = false))   // HLG
        assertEquals(false, MpvOptions.wantsDirect(3840, 23.976, "bt.1886", pictureSubtitle = false)) // 4K 24 fps SDR
        assertEquals(false, MpvOptions.wantsDirect(1920, 60.0, "", pictureSubtitle = false))
        assertEquals(false, MpvOptions.wantsDirect(3840, 50.0, "pq", pictureSubtitle = true))
        assertTrue(MpvOptions.isPictureSubtitle("hdmv_pgs_subtitle"))
        assertEquals(false, MpvOptions.isPictureSubtitle("subrip"))
        assertEquals(false, MpvOptions.isPictureSubtitle("ass"))
    }

    @Test
    fun speedCyclesAndWraps() {
        assertEquals(1.25, MpvOptions.nextSpeed(1.0), 0.0)
        assertEquals(1.0, MpvOptions.nextSpeed(0.75), 0.0)
        assertEquals(1.0, MpvOptions.nextSpeed(3.0), 0.0)
    }
}
