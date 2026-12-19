package com.muselee.harkplayer.ui

import org.junit.Assert.assertTrue
import org.junit.Test

class CoverImagesQueueTest {
    @Test fun coversFromOneHostAreNotLimitedToFive() {
        // 12-19 recording: covers from the one cover host loaded 5 at a time and most of the screen stayed white.
        assertTrue(CoverImages.dispatcher.maxRequestsPerHost >= 16)
        assertTrue(CoverImages.client.dispatcher === CoverImages.dispatcher)
    }
}
