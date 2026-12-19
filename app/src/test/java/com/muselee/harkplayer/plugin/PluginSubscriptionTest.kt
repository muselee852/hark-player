package com.muselee.harkplayer.plugin

import com.muselee.harkplayer.data.Repository
import com.muselee.harkplayer.data.Site
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.nio.file.Files

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class PluginSubscriptionTest {
    private val js = "export default { async home() { return { categories: [] } } };"
    private fun manifest(id: String, adult: Boolean = false) =
        """{"schema":1,"id":"$id","name":"N-$id","version":"1","type":"video","adult":$adult,"entry":"main.js","capabilities":["home","search"],"permissions":{"http":["api.example.com"]}}"""
    private fun bundle(id: String) = PluginFormat.bundleText(PluginFormat.json.parseToJsonElement(manifest(id)) as JsonObject, js)

    @Before fun setUp() = Plugins.init(Files.createTempDirectory("plugins").toFile())

    @Test fun subscriptionInstallsPluginsAndCms() = runTest {
        val sub = """{"name":"S","plugins":[
            {"id":"com.a","name":"A","type":"video","adult":false,"manifest":"packages/a.pandaplugin"},
            {"id":"com.x","name":"X","type":"video","adult":true,"manifest":"packages/x.pandaplugin"}],
            "cms":[{"name":"采集","api":"https://cms.example.com/api.php/provide/vod/"}]}"""
        val fetched = mutableListOf<String>()
        val repo = Repository { url ->
            fetched += url
            when (url) {
                "https://sub.example.com/k/subscription.json" -> sub
                "https://sub.example.com/k/packages/a.pandaplugin" -> bundle("com.a")
                "https://sub.example.com/k/packages/x.pandaplugin" -> bundle("com.x")
                else -> error("unexpected $url")
            }
        }
        val c = repo.loadSubscription("https://sub.example.com/k/subscription.json")
        // 18+ plugins are installed like any other (user, 12-18: don't hide adult content; the 插件 page tags them 18+).
        assertEquals(listOf("com.a", "com.x", "https://cms.example.com/api.php/provide/vod/"), c.sites.map { it.api })
        assertEquals(Site.PLUGIN, c.sites[0].type)
        assertTrue(c.sites[0].searchable)
    }

    @Test fun singleBundleUrlAndManifestUrl() = runTest {
        val repo = Repository { url ->
            when (url) {
                "https://h.example.com/b.idjplugin" -> bundle("com.b")
                "https://h.example.com/c/manifest.json" -> manifest("com.c")
                "https://h.example.com/c/main.js" -> js
                else -> error(url)
            }
        }
        assertEquals("com.b", repo.loadSubscription("https://h.example.com/b.idjplugin").sites.single().api)
        assertEquals("com.c", repo.loadSubscription("https://h.example.com/c/manifest.json").sites.single().api)
        assertEquals(js, Plugins.installed("com.c")!!.source)
    }

    @Test fun failedDownloadKeepsInstalledCopy() = runTest {
        Plugins.install(bundle("com.a"))
        val repo = Repository { url -> if (url.endsWith("subscription.json")) """{"plugins":[{"id":"com.a","manifest":"a.pandaplugin"}]}""" else throw java.io.IOException("offline") }
        assertEquals("com.a", repo.loadSubscription("https://s.example.com/subscription.json").sites.single().api)
    }

    @Test fun installedPluginIsNotDownloadedAgain() = runTest {
        Plugins.install(bundle("com.a"))
        val fetched = mutableListOf<String>()
        val repo = Repository { url -> fetched += url; if (url.endsWith("subscription.json")) """{"plugins":[{"id":"com.a","manifest":"a.pandaplugin"}]}""" else bundle("com.a") }
        assertEquals("com.a", repo.loadSubscription("https://s.example.com/subscription.json").sites.single().api)
        assertEquals(listOf("https://s.example.com/subscription.json"), fetched)
    }

    @Test fun severalSubscriptionsMergeAndOneFailing() = runTest {
        val repo = Repository { url ->
            when (url) {
                "https://h.example.com/b.idjplugin" -> bundle("com.b")
                "https://h.example.com/tv.json" -> """{"sites":[{"key":"k","name":"n","type":1,"api":"https://cms.example.com/api"}]}"""
                else -> throw java.io.IOException("down")
            }
        }
        val (c, failed) = repo.loadSubscriptions("https://h.example.com/b.idjplugin\nhttps://h.example.com/tv.json  https://bad.example.com/x.json")
        assertEquals(listOf("com.b", "https://cms.example.com/api"), c.sites.map { it.api })
        assertEquals(listOf("https://bad.example.com/x.json"), failed)
    }

    @Test fun failedDownloadKeepsInstalledCopyWhenSubscriptionIdDiffers() = runTest {
        // User 12-19: 29 plugins listed, only 27 shown — a re-download failing for a plugin whose subscription id
        // is not its manifest id dropped it, because the installed copy was looked up by the subscription id only.
        val sub = """{"plugins":[{"id":"other.name","manifest":"a.pandaplugin"}]}"""
        var online = true
        val repo = Repository { url ->
            when {
                url.endsWith("subscription.json") -> sub
                online -> bundle("com.real")
                else -> throw java.io.IOException("timeout")
            }
        }
        assertEquals("com.real", repo.loadSubscription("https://s2.example.com/subscription.json").sites.single().api)
        online = false
        assertEquals("com.real", repo.loadSubscription("https://s2.example.com/subscription.json").sites.single().api)
    }
}
