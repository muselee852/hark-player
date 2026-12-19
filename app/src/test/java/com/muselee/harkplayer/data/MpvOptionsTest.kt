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
    fun hdrGoesStraightToAnHdrScreenUnlessAPictureSubtitleIsShown() {
        assertTrue(MpvOptions.wantsDirect("pq", hdrScreen = true, pictureSubtitle = false))   // HDR10
        assertTrue(MpvOptions.wantsDirect("hlg", hdrScreen = true, pictureSubtitle = false))  // HLG
        assertEquals(false, MpvOptions.wantsDirect("pq", hdrScreen = false, pictureSubtitle = false)) // SDR screen
        assertEquals(false, MpvOptions.wantsDirect("bt.1886", hdrScreen = true, pictureSubtitle = false)) // SDR video
        assertEquals(false, MpvOptions.wantsDirect("pq", hdrScreen = true, pictureSubtitle = true))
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
