package com.muselee.harkplayer.download

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.IOException

class SourcesOrderTest {
    @Test fun firstWorkingStepWinsSkippingNullAndFailures() = runBlocking {
        val tried = mutableListOf<Int>()
        val r = Sources.firstOk(listOf<suspend () -> String?>(
            { tried += 0; throw IOException("guest original failed") },
            { tried += 1; null },          // not logged in
            { tried += 2; "transcoded" },
            { tried += 3; "never" },
        ))
        assertEquals("transcoded", r)
        assertEquals(listOf(0, 1, 2), tried)
    }

    @Test fun guestOriginalFirst() = runBlocking {
        assertEquals("original", Sources.firstOk(listOf<suspend () -> String?>({ "original" }, { error("logged-in path must not run") })))
    }

    @Test fun throwsFirstErrorWhenAllFail() = runBlocking {
        val e = runCatching { Sources.firstOk(listOf<suspend () -> String?>({ throw IOException("a") }, { throw IOException("b") })) }.exceptionOrNull()
        assertEquals("a", e?.message)
    }
}
