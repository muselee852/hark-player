package com.muselee.harkplayer.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SourceCatalogTest {
    private fun s(key: String, name: String = key, searchable: Boolean = true, supported: Boolean = true) =
        Site(key, name, if (supported) 1 else 9, "https://cms/$key", searchable)

    private val sites = listOf(s("a"), s("b"), s("c"), s("d", "某某短剧"), s("x", supported = false))

    @Test
    fun groupsPluginsByTypeAndTvboxByName() {
        val p = Site("p", "P", Site.PLUGIN, "p", true)
        assertEquals(SourceGroup.SHORT, SourceCatalog.groupOf(p, "shortdrama"))
        assertEquals(SourceGroup.LIVE, SourceCatalog.groupOf(p, "live"))
        assertEquals(SourceGroup.OTHER, SourceCatalog.groupOf(p, null))
        assertEquals(SourceGroup.SHORT, SourceCatalog.groupOf(s("d", "某某短剧"), null))
        assertEquals(SourceGroup.VIDEO, SourceCatalog.groupOf(s("a"), null))
    }

    @Test
    fun recentKeepsFiveNewestWithoutRepeats() {
        var r = emptyList<String>()
        listOf("1", "2", "3", "4", "5", "6", "3").forEach { r = SourceCatalog.pushRecent(r, it) }
        assertEquals(listOf("3", "6", "5", "4", "2"), r)
        assertEquals(r, SourceCatalog.pushRecent(r, " "))
    }

    @Test
    fun starTogglesAndNewStarGoesFirst() {
        assertEquals(listOf("b", "a"), SourceCatalog.toggleStar(listOf("a"), "b"))
        assertEquals(listOf("a"), SourceCatalog.toggleStar(listOf("b", "a"), "b"))
    }

    @Test
    fun panelPutsRecentAndStarredFirstThenTypesAndSkipsUnsupported() {
        val groups = mapOf("d" to SourceGroup.SHORT)
        val sec = SourceCatalog.sections(sites, groups, recent = listOf("c"), starred = listOf("b", "c"))
        assertEquals(listOf(SourceCatalog.PINNED, "影视", "短剧"), sec.map { it.title })
        assertEquals(listOf("c", "b"), sec[0].sites.map { it.key })
        assertEquals(listOf("a", "b", "c"), sec[1].sites.map { it.key })
        assertTrue(sec.none { b -> b.sites.any { it.key == "x" } })
    }

    @Test
    fun panelQueryShowsOneBlockOfMatches() {
        val sec = SourceCatalog.sections(sites, emptyMap(), emptyList(), emptyList(), query = "短剧")
        assertEquals(listOf("d"), sec.single().sites.map { it.key })
        assertTrue(SourceCatalog.sections(sites, emptyMap(), emptyList(), emptyList(), query = "zzz").isEmpty())
    }

    @Test
    fun tabsStartWithRecentThenStarredThenTheRest() {
        val order = SourceCatalog.tabOrder(sites, recent = listOf("c"), starred = listOf("d", "c"))
        assertEquals(listOf("c", "d", "a", "b"), order.map { it.key })
    }

    @Test
    fun firstSearchIsStarredRecentCurrentCappedAndRestIsTheOthers() {
        val many = (1..30).map { s("s$it") } + s("ns", searchable = false)
        val first = SourceCatalog.searchFirst(many, starred = (1..15).map { "s$it" }, recent = (10..25).map { "s$it" } + "ns", current = "s30")
        assertEquals(SourceCatalog.SEARCH_CAP, first.size)
        assertEquals("s1", first.first().key)
        assertTrue(first.none { it.key == "ns" })
        val rest = SourceCatalog.searchRest(many, first.map { it.key }.toSet())
        assertEquals(10, rest.size)
        assertTrue(rest.none { it.key == "ns" })
    }
}
