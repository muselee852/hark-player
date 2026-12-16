package com.muselee.harkplayer.data

import android.content.Context
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.dataStore by preferencesDataStore(name = "settings")

class Settings(private val context: Context) {
    private val subscriptionKey = stringPreferencesKey("subscription_url")
    private val siteKey = stringPreferencesKey("site_key")

    val subscriptionUrl: Flow<String> = context.dataStore.data.map { it[subscriptionKey] ?: "" }
    val siteKeyFlow: Flow<String> = context.dataStore.data.map { it[siteKey] ?: "" }

    suspend fun setSubscriptionUrl(url: String) = context.dataStore.edit { it[subscriptionKey] = url.trim() }
    suspend fun setSiteKey(key: String) = context.dataStore.edit { it[siteKey] = key }
}
