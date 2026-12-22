package com.muselee.harkplayer.player

import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.HttpDataSource
import android.net.Uri
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@UnstableApi
@RunWith(RobolectricTestRunner::class)
class NoRetryOnRefusalTest {
    private fun http(code: Int) = HttpDataSource.InvalidResponseCodeException(code, null, null, emptyMap(), DataSpec(Uri.parse("https://x/a.m3u8")), ByteArray(0))

    @Test fun refusedLinksAreNotRetried() {
        assertTrue(NoRetryOnRefusal.refused(http(403)))
        assertTrue(NoRetryOnRefusal.refused(http(404)))
        assertFalse(NoRetryOnRefusal.refused(http(503)))
        assertFalse(NoRetryOnRefusal.refused(java.io.IOException("timeout")))
    }
}
