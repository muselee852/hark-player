package com.muselee.harkplayer.data

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull

/** 筛选: reads filter definitions and builds what is sent back for the user's picks. Pure. */
object Filters {
    /** Category id of an idj1 plugin's filterPanel (the plugin is then asked for category `__filter`). */
    const val PANEL_ID = "__filter"

    /**
     * TVBox `filters`: `{tid: [row]}`; a row is CatVod `{key, name, value:[{n, v}], init?}`
     * or `{key, label, options:[{value, label}]}`. Rows with no key or no values are dropped.
     */
    fun parseTvbox(e: JsonElement?): Map<String, List<Filter>> {
        val o = e as? JsonObject ?: return emptyMap()
        return o.mapNotNull { (tid, rows) ->
            val list = (rows as? JsonArray).orEmpty().mapNotNull { row(it as? JsonObject) }
            if (list.isEmpty()) null else tid to list
        }.toMap()
    }

    private fun row(r: JsonObject?): Filter? {
        r ?: return null
        val key = r.s("key").ifEmpty { return null }
        val raw = (r["value"] as? JsonArray) ?: (r["options"] as? JsonArray) ?: return null
        val values = raw.mapNotNull { v ->
            val o = v as? JsonObject ?: return@mapNotNull null
            val name = o.s("n").ifEmpty { o.s("label") }.ifEmpty { o.s("name") }
            val value = if (o["v"] != null) o.s("v") else o.s("value")
            if (name.isEmpty()) null else FilterValue(name, value)
        }
        if (values.isEmpty()) return null
        return Filter(key, r.s("name").ifEmpty { r.s("label") }.ifEmpty { key }, values)
    }

    /** idj1 `filterPanel()` → `{rows:[{type, name, selectType?, items:[{id, name}]}]}`. */
    fun parsePanel(o: JsonObject): List<Filter> = (o["rows"] as? JsonArray).orEmpty().mapNotNull { e ->
        val r = e as? JsonObject ?: return@mapNotNull null
        val key = r.s("type").ifEmpty { return@mapNotNull null }
        val values = (r["items"] as? JsonArray).orEmpty().mapNotNull { v ->
            val i = v as? JsonObject ?: return@mapNotNull null
            val name = i.s("name")
            if (name.isEmpty()) null else FilterValue(name, i.s("id"))
        }
        if (values.isEmpty()) null
        else Filter(key, r.s("name").ifEmpty { key }, values,
            multi = r.s("selectType") == "multi" || (r["selectType"] as? JsonPrimitive)?.intOrNull == 2)
    }

    /** The extend map sent to a spider / plugin: only rows the user set to a non-empty value. */
    fun extend(picked: Map<String, String>): Map<String, String> = picked.filter { (k, v) -> k.isNotBlank() && v.isNotEmpty() }

    /** What a row shows as picked: the user's pick, else the row's first value (usually 全部). */
    fun selected(f: Filter, picked: Map<String, String>): String = picked[f.key] ?: f.values.first().value

    /** Short summary of active picks for the 筛选 button, e.g. "动作 · 2024". */
    fun summary(filters: List<Filter>, picked: Map<String, String>): String =
        filters.mapNotNull { f -> picked[f.key]?.takeIf { it.isNotEmpty() }?.let { v -> f.values.firstOrNull { it.value == v }?.name } }
            .joinToString(" · ")

    private fun JsonObject.s(k: String): String = when (val v = this[k]) {
        is JsonPrimitive -> v.contentOrNull.orEmpty().trim()
        else -> ""
    }

    private fun JsonArray?.orEmpty(): List<JsonElement> = this ?: emptyList()
}
