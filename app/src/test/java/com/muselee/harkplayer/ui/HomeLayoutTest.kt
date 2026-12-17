package com.muselee.harkplayer.ui

import com.muselee.harkplayer.data.Vod
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class HomeLayoutTest {
    private fun v(id: String, pic: String = "https://img/$id.jpg") = Vod(id = id, name = "n$id", pic = pic)

    @Test
    fun heroTakesFirstItemsWithCoverAndGridKeepsTheRest() {
        val list = listOf(v("1"), v("2", pic = ""), v("3"), v("4"))
        val home = HomeLayout.split(list, searching = false, max = 2)
        assertEquals(listOf("1", "3"), home.hero.map { it.id })
        assertEquals(listOf("2", "4"), home.grid.map { it.id })
    }

    @Test
    fun noHeroWhileSearching() {
        val list = listOf(v("1"), v("2"))
        val home = HomeLayout.split(list, searching = true)
        assertTrue(home.hero.isEmpty())
        assertEquals(list, home.grid)
    }

    @Test
    fun noHeroForTinyLists() {
        // One or two items: a banner would leave the page empty below it, so they stay in the grid.
        val home = HomeLayout.split(listOf(v("1"), v("2")), searching = false)
        assertTrue(home.hero.isEmpty())
        assertEquals(2, home.grid.size)
    }

    @Test
    fun duplicateIdsAreKeptInGrid() {
        // Sites sometimes repeat an item; only the exact hero entries leave the grid.
        val a = v("1"); val b = v("1")
        val home = HomeLayout.split(listOf(a, v("2"), v("3"), b), searching = false, max = 1)
        assertEquals(listOf(a), home.hero)
        assertEquals(3, home.grid.size)
    }
}
