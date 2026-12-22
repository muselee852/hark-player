package com.muselee.harkplayer.player

import org.junit.Assert.assertEquals
import org.junit.Test

class AheadWindowTest {
    @Test fun nothingWhileStartingOrBuffering() {
        assertEquals(0, AheadWindow.depth(30_000, 1_000, 180_000, buffering = false))
        assertEquals(0, AheadWindow.depth(30_000, 60_000, 180_000, buffering = true))
    }

    @Test fun deeperWithMoreBufferedAhead() {
        assertEquals(1, AheadWindow.depth(2_000, 10_000, 180_000, false))
        assertEquals(2, AheadWindow.depth(8_000, 10_000, 180_000, false))
        assertEquals(5, AheadWindow.depth(25_000, 10_000, 180_000, false))
    }

    @Test fun lowerBarPastHalf() {
        assertEquals(5, AheadWindow.depth(12_000, 100_000, 180_000, false))
        assertEquals(3, AheadWindow.depth(5_000, 100_000, 180_000, false))
    }

    @Test fun unknownBufferOnlyNextAfterAWhile() {
        assertEquals(0, AheadWindow.depth(-1, 5_000, 180_000, false))
        assertEquals(1, AheadWindow.depth(-1, 25_000, 180_000, false))
    }
}
