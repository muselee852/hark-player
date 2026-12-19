package com.muselee.harkplayer.ui

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test
import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec

class CoverImagesTest {
    private val key = "0123456789abcdef"
    private val iv = "fedcba9876543210"

    @Test fun marksOnlyAesCbc() {
        assertEquals("https://i/x.jpg#harkaes=$key:$iv", CoverImages.withAes("https://i/x.jpg", "aes", "cbc", key, iv))
        assertEquals("https://i/x.jpg", CoverImages.withAes("https://i/x.jpg", "aes", "ecb", key, iv))
        assertEquals("https://i/x.jpg", CoverImages.withAes("https://i/x.jpg", "", "", "", ""))
    }

    @Test fun decryptsAndDropsTrailingPartialBlock() {
        val plain = ByteArray(32) { it.toByte() }
        val c = Cipher.getInstance("AES/CBC/NoPadding")
        c.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key.toByteArray(), "AES"), IvParameterSpec(iv.toByteArray()))
        val enc = c.doFinal(plain) + byteArrayOf(1, 2, 3)
        assertArrayEquals(plain, CoverImages.decrypt(enc, key, iv))
    }
}
