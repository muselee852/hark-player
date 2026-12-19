package com.muselee.harkplayer.player

import androidx.media3.common.MimeTypes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MpvRoutingTest {
    @Test fun assSubtitlesGoToMpv() {
        assertEquals("ASS 特效字幕", MpvRouting.reasonForSubtitles(listOf(MimeTypes.APPLICATION_SUBRIP, MimeTypes.TEXT_SSA)))
        assertNull(MpvRouting.reasonForSubtitles(listOf(MimeTypes.APPLICATION_SUBRIP)))
    }

    @Test fun fileNameDecidesWhenUrlHasNoExtension() {
        assertFalse(PlayerLauncher.prefersMpv("http://127.0.0.1:5000/stream/abc"))
        assertTrue(PlayerLauncher.prefersMpv("阿凡达.2009.UHD.BluRay.m2ts"))
        assertFalse(PlayerLauncher.prefersMpv("敦煌英雄.2160p.HDR.mkv")) // MKV tries ExoPlayer first
    }

    @Test fun heavyVideoStaysOnExoPlayer() {
        assertTrue(MpvRouting.isHeavy(androidx.media3.common.C.COLOR_TRANSFER_ST2084, 3840, 50f)) // HDR10
        assertTrue(MpvRouting.isHeavy(androidx.media3.common.C.COLOR_TRANSFER_HLG, 1920, 25f))
        assertTrue(MpvRouting.isHeavy(null, 3840, 50f))   // 4K 50 fps SDR
        assertFalse(MpvRouting.isHeavy(null, 3840, 25f))  // 4K 25 fps SDR
        assertFalse(MpvRouting.isHeavy(androidx.media3.common.C.COLOR_TRANSFER_SDR, 1920, 60f))
    }
}
