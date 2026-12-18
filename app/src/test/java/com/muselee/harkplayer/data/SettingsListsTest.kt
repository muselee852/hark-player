package com.muselee.harkplayer.data

import org.junit.Assert.assertEquals
import org.junit.Test

class SettingsListsTest {
    @Test
    fun searchHistoryIsNewestFirstWithoutRepeatsOrBlanks() {
        var h = emptyList<String>()
        listOf("a", "b", " a ", "", "c").forEach { h = Settings.addKeyword(h, it, max = 2) }
        assertEquals(listOf("c", "a"), h)
    }

    @Test
    fun subscriptionTextSplitsIntoCleanUrls() {
        assertEquals(listOf("https://a", "https://b"), Settings.urls(" https://a\n\nhttps://b https://a "))
    }
}
