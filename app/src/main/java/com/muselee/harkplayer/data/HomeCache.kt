package com.muselee.harkplayer.data

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File

/**
 * The last loaded subscription and the last home list, kept on disk so a cold start (the phone killed the app in the
 * background) shows the home at once; the network copy is then loaded quietly behind it.
 */
class HomeCache(private val dir: File) {
    @Serializable
    private data class Sub(val text: String, val config: SubscriptionConfig, val failed: List<String>)

    /** What the home list showed for [siteKey]: the source's first page (or its first category's). */
    @Serializable
    data class Home(val siteKey: String, val categories: List<Category>, val filters: Map<String, List<Filter>>,
                    val categoryId: String?, val videos: List<Vod>, val pageCount: Int, val next: Map<String, String>)

    private val json = Json { ignoreUnknownKeys = true }
    private val subFile get() = File(dir, "subscription.json")
    /** One file per source (user 12-19: switching back to a source showed a blank page and loaded again). */
    private fun homeFile(siteKey: String) = File(dir, "home-" + Integer.toHexString(siteKey.hashCode()) + ".json")

    /** The config last loaded for exactly this subscription [text], with the urls that failed then. */
    fun subscription(text: String): Pair<SubscriptionConfig, List<String>>? = runCatching {
        json.decodeFromString(Sub.serializer(), subFile.readText()).takeIf { it.text == text }?.let { it.config to it.failed }
    }.getOrNull()

    fun saveSubscription(text: String, config: SubscriptionConfig, failed: List<String>) =
        write(subFile, json.encodeToString(Sub.serializer(), Sub(text, config, failed)))

    fun home(siteKey: String): Home? = runCatching {
        json.decodeFromString(Home.serializer(), homeFile(siteKey).readText()).takeIf { it.siteKey == siteKey }
    }.getOrNull()

    fun saveHome(home: Home) = write(homeFile(home.siteKey), json.encodeToString(Home.serializer(), home))

    /** Write then rename, so a kill mid-write never leaves a half file behind. */
    private fun write(f: File, text: String) = runCatching {
        dir.mkdirs()
        val tmp = File(dir, f.name + ".tmp")
        tmp.writeText(text)
        if (!tmp.renameTo(f)) { f.delete(); tmp.renameTo(f) }
    }
}
