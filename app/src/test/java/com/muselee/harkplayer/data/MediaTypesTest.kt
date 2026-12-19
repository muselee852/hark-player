package com.muselee.harkplayer.data

import androidx.media3.common.MimeTypes
import com.muselee.harkplayer.player.MediaTypes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class MediaTypesTest {
    @Test
    fun guessesHls() {
        assertEquals(MimeTypes.APPLICATION_M3U8, MediaTypes.guess("https://a.com/x/index.m3u8"))
        assertEquals(MimeTypes.APPLICATION_M3U8, MediaTypes.guess("https://a.com/x/index.m3u8?token=1"))
        assertEquals(MimeTypes.APPLICATION_M3U8, MediaTypes.guess("https://a.com/play?type=m3u8&id=2"))
    }

    @Test
    fun guessesDashAndRtsp() {
        assertEquals(MimeTypes.APPLICATION_MPD, MediaTypes.guess("https://a.com/manifest.mpd"))
        assertEquals(MimeTypes.APPLICATION_RTSP, MediaTypes.guess("rtsp://cam.local/stream"))
    }

    @Test
    fun leavesProgressiveFilesToExtractors() {
        assertNull(MediaTypes.guess("https://a.com/movie.mkv"))
        assertNull(MediaTypes.guess("https://a.com/movie.mp4?m3u8=no"))
    }
}

class KernelRoutingTest {
    @Test
    fun localAndRemuxFilesUseMpv() {
        org.junit.Assert.assertTrue(com.muselee.harkplayer.player.PlayerLauncher.prefersMpv("content://media/external/video/1"))
        org.junit.Assert.assertFalse(com.muselee.harkplayer.player.PlayerLauncher.prefersMpv("http://nas:5005/movie.MKV"))
        org.junit.Assert.assertTrue(com.muselee.harkplayer.player.PlayerLauncher.prefersMpv("https://nas/BDMV/STREAM/00001.m2ts?x=1"))
    }

    @Test
    fun streamsUseExo() {
        org.junit.Assert.assertFalse(com.muselee.harkplayer.player.PlayerLauncher.prefersMpv("https://cdn.example.com/index.m3u8"))
        org.junit.Assert.assertFalse(com.muselee.harkplayer.player.PlayerLauncher.prefersMpv("https://cdn.example.com/a.mp4"))
    }
}
