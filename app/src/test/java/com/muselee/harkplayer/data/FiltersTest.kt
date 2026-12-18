package com.muselee.harkplayer.data

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class FiltersTest {
    @Test
    fun readsCatVodAndLabelStyleRowsAndDropsEmptyOnes() {
        val f = Filters.parseTvbox(Json.parseToJsonElement("""
            {"1":[{"key":"class","name":"类型","value":[{"n":"全部","v":""},{"n":"动作","v":"动作"}]},
                  {"key":"year","label":"年份","options":[{"label":"2024","value":"2024"}]},
                  {"key":"","name":"坏","value":[{"n":"x","v":"x"}]},
                  {"key":"area","name":"地区","value":[]}],
             "2":[]}
        """))
        assertEquals(setOf("1"), f.keys)
        val rows = f.getValue("1")
        assertEquals(listOf("class", "year"), rows.map { it.key })
        assertEquals("年份", rows[1].name)
        assertEquals(FilterValue("动作", "动作"), rows[0].values[1])
        assertTrue(Filters.parseTvbox(null).isEmpty())
    }

    @Test
    fun readsPluginFilterPanelWithMultiSelect() {
        val rows = Filters.parsePanel(Json.parseToJsonElement("""
            {"rows":[{"type":"tag","name":"标签","selectType":"multi","items":[{"id":"1","name":"甜宠"}]},
                     {"type":"sort","items":[{"id":"hot","name":"最热"}]},{"type":"none","items":[]}]}
        """) as JsonObject)
        assertEquals(listOf("tag", "sort"), rows.map { it.key })
        assertTrue(rows[0].multi)
        assertEquals("sort", rows[1].name)
    }

    @Test
    fun extendKeepsOnlySetValuesAndSelectedFallsBackToFirst() {
        val row = Filter("class", "类型", listOf(FilterValue("全部", ""), FilterValue("动作", "动作")))
        assertEquals(mapOf("class" to "动作"), Filters.extend(mapOf("class" to "动作", "year" to "", "" to "x")))
        assertEquals("", Filters.selected(row, emptyMap()))
        assertEquals("动作", Filters.selected(row, mapOf("class" to "动作")))
        assertEquals("动作", Filters.summary(listOf(row), mapOf("class" to "动作")))
    }
}
