package com.muselee.harkplayer.player

import androidx.media3.common.C
import androidx.media3.common.ColorInfo
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class DvBaseLayerTest {
    private fun dv(codecs: String, range: Int, transfer: Int) = Format.Builder()
        .setSampleMimeType(MimeTypes.VIDEO_DOLBY_VISION).setCodecs(codecs)
        .setColorInfo(ColorInfo.Builder().setColorSpace(C.COLOR_SPACE_BT2020).setColorRange(range).setColorTransfer(transfer).build())
        .build()

    @Test fun profile7LimitedRangeUsesHevcBaseLayer() {
        // UHD Blu-ray remux (12-19: 功夫 4K went to mpv software decoding).
        assertTrue(DvBaseLayer.hevcFallbackAllowed(dv("dvhe.07.06", C.COLOR_RANGE_LIMITED, C.COLOR_TRANSFER_ST2084)))
    }

    @Test fun profile7FullRangeAndProfile5AreLeftAlone() {
        assertFalse(DvBaseLayer.hevcFallbackAllowed(dv("dvhe.07.06", C.COLOR_RANGE_FULL, C.COLOR_TRANSFER_ST2084)))
        assertFalse(DvBaseLayer.hevcFallbackAllowed(dv("dvhe.05.06", C.COLOR_RANGE_LIMITED, C.COLOR_TRANSFER_ST2084)))
    }

    @Test fun profile8AndPlainHevcUnchanged() {
        // Media3 1.9.4 already falls back for profile 8 by itself.
        assertFalse(DvBaseLayer.hevcFallbackAllowed(dv("dvhe.08.06", C.COLOR_RANGE_LIMITED, C.COLOR_TRANSFER_ST2084)))
        assertFalse(DvBaseLayer.hevcFallbackAllowed(Format.Builder().setSampleMimeType(MimeTypes.VIDEO_H265).build()))
    }
}
