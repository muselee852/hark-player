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

    val subscriptionUrl: Flow<String> = context.dataStore.data.map { it[subscriptionKey] ?: "" }
    val siteKeyFlow: Flow<String> = context.dataStore.data.map { it[siteKey] ?: "" }

    suspend fun setSubscriptionUrl(url: String) = context.dataStore.edit { it[subscriptionKey] = url.trim() }
    suspend fun setSiteKey(key: String) = context.dataStore.edit { it[siteKey] = key }

    suspend fun subChoices(): Map<String, String> = context.dataStore.data.map { p ->
        runCatching { (Json.parseToJsonElement(p[subChoiceKey] ?: "{}") as JsonObject).mapValues { (it.value as JsonPrimitive).content } }.getOrDefault(emptyMap())
    }.first()

    suspend fun setSubChoice(parent: String, url: String) {
        val all = subChoices() + (parent to url)
        context.dataStore.edit { it[subChoiceKey] = JsonObject(all.mapValues { e -> JsonPrimitive(e.value) }).toString() }
    }
}
