package com.muselee.harkplayer.data

import android.content.Context
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

private val Context.dataStore by preferencesDataStore(name = "settings")

class Settings(private val context: Context) {
    private val subscriptionKey = stringPreferencesKey("subscription_url")
    private val siteKey = stringPreferencesKey("site_key")
    /** Multi-repo subscriptions: JSON object, repo list url → the sub-config url the user picked. */
    private val subChoiceKey = stringPreferencesKey("sub_choices")
    /** 搜索历史 / 我的常用片源 / 最近使用片源: JSON arrays of strings, newest first. */
    private val searchHistoryKey = stringPreferencesKey("search_history")
    private val starredKey = stringPreferencesKey("starred_sites")
    private val recentKey = stringPreferencesKey("recent_sites")
    /** 插件 page: sources switched off / deleted by the user (site keys). */
    private val disabledKey = stringPreferencesKey("disabled_sites")
    private val removedKey = stringPreferencesKey("removed_sites")
    /** 一键更新插件 last result line, e.g. "12-18 11:52 · 已更新 120 个，失败 6 个". */
    private val lastUpdateKey = stringPreferencesKey("last_plugin_update")

    val subscriptionUrl: Flow<String> = context.dataStore.data.map { it[subscriptionKey] ?: "" }
    val siteKeyFlow: Flow<String> = context.dataStore.data.map { it[siteKey] ?: "" }

    suspend fun setSubscriptionUrl(url: String) = context.dataStore.edit { it[subscriptionKey] = url.trim() }
    suspend fun setSiteKey(key: String) = context.dataStore.edit { it[siteKey] = key }

    val lastUpdate: Flow<String> = context.dataStore.data.map { it[lastUpdateKey] ?: "" }
    suspend fun setLastUpdate(line: String) = context.dataStore.edit { it[lastUpdateKey] = line }

    val searchHistory: Flow<List<String>> = list(searchHistoryKey)
    val starredSites: Flow<List<String>> = list(starredKey)
    val recentSites: Flow<List<String>> = list(recentKey)

    suspend fun addSearch(keyword: String) = setList(searchHistoryKey, addKeyword(searchHistory.first(), keyword))
    suspend fun clearSearches() { context.dataStore.edit { it.remove(searchHistoryKey) } }
    suspend fun setStarredSites(keys: List<String>) = setList(starredKey, keys)
    suspend fun setRecentSites(keys: List<String>) = setList(recentKey, keys)
    val disabledSites: Flow<List<String>> = list(disabledKey)
    val removedSites: Flow<List<String>> = list(removedKey)
    suspend fun setDisabledSites(keys: List<String>) = setList(disabledKey, keys)
    suspend fun setRemovedSites(keys: List<String>) = setList(removedKey, keys)

    private fun list(key: androidx.datastore.preferences.core.Preferences.Key<String>): Flow<List<String>> = context.dataStore.data.map { p ->
        runCatching { (Json.parseToJsonElement(p[key] ?: "[]") as kotlinx.serialization.json.JsonArray).map { (it as JsonPrimitive).content } }.getOrDefault(emptyList())
    }

    private suspend fun setList(key: androidx.datastore.preferences.core.Preferences.Key<String>, values: List<String>) {
        context.dataStore.edit { it[key] = kotlinx.serialization.json.JsonArray(values.map { v -> JsonPrimitive(v) }).toString() }
    }

    suspend fun subChoices(): Map<String, String> = context.dataStore.data.map { p ->
        runCatching { (Json.parseToJsonElement(p[subChoiceKey] ?: "{}") as JsonObject).mapValues { (it.value as JsonPrimitive).content } }.getOrDefault(emptyMap())
    }.first()

    suspend fun setSubChoice(parent: String, url: String) {
        val all = subChoices() + (parent to url)
        context.dataStore.edit { it[subChoiceKey] = JsonObject(all.mapValues { e -> JsonPrimitive(e.value) }).toString() }
    }

    companion object {
        /** The subscription text (one url per line / space separated) as a clean list. */
        fun urls(text: String): List<String> = text.split(Regex("\\s+")).filter { it.isNotBlank() }.distinct()

        /** Newest first, no duplicates, at most [max]. */
        fun addKeyword(list: List<String>, keyword: String, max: Int = 20): List<String> {
            val k = keyword.trim()
            if (k.isEmpty()) return list
            return (listOf(k) + list.filterNot { it == k }).take(max)
        }
    }
}
