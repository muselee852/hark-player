package com.muselee.harkplayer.plugin

import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.security.MessageDigest
import java.util.Base64

class PluginManifestTest {
    private val js = "export default { async home() { return { categories: [] } } };"
    private fun sha(s: String) = "sha256-" + Base64.getEncoder().encodeToString(MessageDigest.getInstance("SHA-256").digest(s.toByteArray()))

    private fun manifest(extra: String = "", integrity: String = sha(js), type: String = "video") = """
        {"schema":1,"id":"com.example.demo","name":"Demo","version":"1.2.0","type":"$type","adult":false,
         "entry":"main.js","capabilities":["home","category","search","detail","play"],
         "permissions":{"http":["api.example.com","*.cdn.example.com"],"media":["*.media.example.com"],"login":true,"storage":true,"proxy":"direct"},
         "settings":[{"key":"token","name":"Token","type":"secret","default":""},{"key":"mirror","name":"镜像","type":"select","default":"a","options":["a","b"]}],
         "loginUrl":"https://api.example.com/login",
         "integrity":{"files":{"main.js":"$integrity"}} $extra}
    """.trimIndent()

    private fun bundle(m: String = manifest(), src: String = js) =
        PluginFormat.bundleText(PluginFormat.json.parseToJsonElement(m) as JsonObject, src)

    @Test fun parsesBundleManifest() {
        val b = PluginFormat.parseBundle(bundle())
        val m = b.manifest
        assertEquals("com.example.demo", m.id)
        assertEquals("video", m.type)
        assertEquals(js, b.source)
        assertTrue(m.storage && m.login && m.direct)
        assertEquals("https://api.example.com/login", m.loginUrl)
        assertEquals(listOf("token", "mirror"), m.settings.map { it.key })
        assertEquals(listOf("a", "b"), m.settings[1].options)
    }

    @Test fun integrityMismatchIsRejected() {
        try { PluginFormat.parseBundle(bundle(src = js + "//changed")); fail() } catch (e: PluginException) { assertEquals("E_INSTALL", e.code) }
    }

    @Test fun missingIntegrityIsAllowed() {
        val m = manifest().replace(Regex(""","integrity":\{"files":\{[^}]*\}\}"""), "")
        assertEquals(js, PluginFormat.parseBundle(bundle(m)).source)
    }

    @Test fun unsupportedTypeIsRejected() {
        try { PluginFormat.parseBundle(bundle(manifest(type = "comic"))); fail() } catch (e: PluginException) { assertEquals("E_UNSUPPORTED", e.code) }
    }

    @Test fun badDomainRuleIsRejected() {
        try { PluginFormat.parseBundle(bundle(manifest().replace("api.example.com\",", "*\","))); fail() } catch (e: PluginException) { assertEquals("E_INSTALL", e.code) }
    }

    @Test fun domainRules() {
        val exact = DomainRule.parse("api.example.com")!!
        val wild = DomainRule.parse("*.example.com")!!
        assertTrue(exact.matches("API.example.com"))
        assertFalse(exact.matches("x.api.example.com"))
        assertTrue(wild.matches("example.com"))
        assertTrue(wild.matches("a.b.example.com"))
        assertFalse(wild.matches("badexample.com"))
        assertNull(DomainRule.parse("*"))
        assertNull(DomainRule.parse("1.2.3.4"))
        assertNull(DomainRule.parse("a.com:8080"))
    }

    @Test fun mediaFallsBackToHttpAndIncludesIt() {
        val m = PluginFormat.parseBundle(bundle()).manifest
        assertTrue(m.media.allows("v.media.example.com"))
        assertTrue(m.media.allows("x.cdn.example.com"))
        assertFalse(m.http.allows("v.media.example.com"))
    }

    @Test fun detectsFormats() {
        fun kind(s: String) = PluginFormat.detect(PluginFormat.json.parseToJsonElement(s) as JsonObject)
        assertEquals(PluginFormat.Kind.SUBSCRIPTION, kind("""{"name":"x","plugins":[]}"""))
        assertEquals(PluginFormat.Kind.BUNDLE, kind(bundle()))
        assertEquals(PluginFormat.Kind.MANIFEST, kind(manifest()))
        assertEquals(PluginFormat.Kind.OTHER, kind("""{"sites":[]}"""))
    }

    @Test fun subscriptionResolvesRelativeManifests() {
        val o = PluginFormat.json.parseToJsonElement("""
            {"name":"订阅","plugins":[{"id":"a","name":"A","version":"1","type":"video","adult":false,"manifest":"packages/a.pandaplugin"},
              {"id":"b","name":"B","manifest":"https://other.example.com/b.idjplugin","adult":true}],
             "cms":[{"name":"采集","api":"https://cms.example.com/api.php/provide/vod/"}]}
        """) as JsonObject
        val s = PluginFormat.parseSubscription(o, "https://sub.example.com/key/subscription.json")
        assertEquals("https://sub.example.com/key/packages/a.pandaplugin", s.plugins[0].manifest)
        assertEquals("https://other.example.com/b.idjplugin", s.plugins[1].manifest)
        assertTrue(s.plugins[1].adult)
        assertEquals("https://cms.example.com/api.php/provide/vod/", s.cms.single().api)
    }

    @Test fun cookieShareMustStayInsideHttpDomains() {
        val bad = manifest(""","x":1""").replace("\"proxy\":\"direct\"", "\"proxy\":\"direct\",\"cookieShare\":[{\"from\":\"api.example.com\",\"to\":[\"evil.com\"],\"names\":[\"sid\"]}]")
        try { PluginFormat.parseBundle(bundle(bad)); fail() } catch (e: PluginException) { assertEquals("E_INSTALL", e.code) }
    }
}
