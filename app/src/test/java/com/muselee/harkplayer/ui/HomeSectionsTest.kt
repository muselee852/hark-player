package com.muselee.harkplayer.ui

import com.muselee.harkplayer.data.Category
import com.muselee.harkplayer.data.Vod
import org.junit.Assert.assertEquals
import org.junit.Test

class HomeSectionsTest {
    private fun v(id: Int, type: String) = Vod(id = "$id", name = "n$id", typeName = type)

    @Test
    fun groupsByTypeWhenThereAreTwoBigGroups() {
        val list = (1..3).map { v(it, "电视剧") } + (4..6).map { v(it, "电影") } + v(7, "动漫") + v(8, "")
        val s = HomeSections.split(list, listOf(Category("2", "电视剧")))
        assertEquals(listOf("热门电视剧", "热门电影", "更多推荐"), s.map { it.title })
        assertEquals("2", s[0].categoryId)
        assertEquals(null, s[1].categoryId)
        assertEquals(listOf("7", "8"), s[2].videos.map { it.id })
    }

    @Test
    fun oneBlockWhenTypesDoNotSplitWell() {
        val list = (1..5).map { v(it, if (it < 4) "电视剧" else "") }
        assertEquals(listOf("热门推荐"), HomeSections.split(list, emptyList()).map { it.title })
        assertEquals(emptyList<Any>(), HomeSections.split(emptyList(), emptyList()))
    }
}
