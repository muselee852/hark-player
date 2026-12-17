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
        assertTrue(PlayerLauncher.prefersMpv("阿凡达.2009.UHD.BluRay.Remux.mkv"))
    }
}
