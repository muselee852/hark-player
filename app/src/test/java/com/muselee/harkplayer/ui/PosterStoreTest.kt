package com.muselee.harkplayer.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PosterStoreTest {
    // Same key the poster worker expects: sha256 hex of the cover address (checked with `printf ... | sha256sum`).
    @Test fun keyIsSha256Hex() {
        assertEquals(64, PosterStore.key("https://example.com/a.jpg").length)
        assertEquals(PosterStore.key("https://example.com/a.jpg"), PosterStore.key("https://example.com/a.jpg"))
        assertTrue(PosterStore.key("x").matches(Regex("[0-9a-f]{64}")))
        assertEquals("2d711642b726b04401627ca9fbac32f5c8530fb1903cc4db02258717921a4881", PosterStore.key("x"))
    }

    @Test fun recognisesWebpOnly() {
        val webp = "RIFF".toByteArray() + byteArrayOf(0, 0, 0, 0) + "WEBPVP8 ".toByteArray()
        assertTrue(PosterStore.isWebp(webp))
        assertFalse(PosterStore.isWebp(byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0, 0, 0, 0, 0, 0, 0, 0, 0, 0)))
        assertFalse(PosterStore.isWebp(ByteArray(4)))
    }

    @Test fun breakerSkipsStoreAfterThreeFailuresForFiveMinutes() {
        var t = 0L
        val b = PosterStore.Breaker(now = { t })
        b.failed(); b.failed(); assertFalse(b.open())
        b.ok(); b.failed(); b.failed(); assertFalse(b.open()) // an answer in between resets the count
        b.failed(); assertTrue(b.open())
        t += 5 * 60_000L - 1; assertTrue(b.open())
        t += 1; assertFalse(b.open())
    }
}
