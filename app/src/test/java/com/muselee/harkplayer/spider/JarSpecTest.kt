package com.muselee.harkplayer.spider

import com.github.catvod.crawler.Spider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.file.Files
import java.util.Base64
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class JarSpecTest {
    private val dir = Files.createTempDirectory("jar").toFile()

    private fun zip(vararg names: String): ByteArray = ByteArrayOutputStream().also { b ->
        ZipOutputStream(b).use { z -> names.forEach { z.putNextEntry(ZipEntry(it)); z.write(byteArrayOf(1, 2, 3)); z.closeEntry() } }
    }.toByteArray()

    @Test
    fun parsesMd5SuffixAndImgPrefix() {
        assertEquals(JarSpec.Spec("https://h/a.jar", "abc", false), JarSpec.parse("https://h/a.jar;md5;abc"))
        assertEquals(JarSpec.Spec("https://h/a.png", "", true), JarSpec.parse("img+https://h/a.png"))
        assertEquals(JarSpec.Spec("https://h/a.jar", "", false), JarSpec.parse(" https://h/a.jar "))
    }

    @Test
    fun extractsJarHiddenAfterImageMarker() {
        val jar = zip("classes.dex")
        val png = byteArrayOf(0x89.toByte(), 'P'.code.toByte(), 'N'.code.toByte(), 'G'.code.toByte(), 0, 1, 2, 3)
        val img = png + "abcdEFG0**".toByteArray() + Base64.getEncoder().encodeToString(jar).toByteArray()
        assertTrue(JarSpec.extractFromImage(img).contentEquals(jar))
    }

    @Test(expected = SpiderException::class)
    fun imageWithoutMarkerFails() { JarSpec.extractFromImage(byteArrayOf(1, 2, 3)) }

    @Test
    fun onlyDexJarsAreLoadable() {
        val dex = File(dir, "d.jar").apply { writeBytes(zip("classes.dex")) }
        val jvm = File(dir, "j.jar").apply { writeBytes(zip("com/x/A.class")) }
        assertTrue(JarSpec.hasDex(dex))
        assertFalse(JarSpec.hasDex(jvm))
        assertFalse(JarSpec.hasDex(File(dir, "missing.jar")))
    }

    @Test
    fun className() = assertEquals("com.github.catvod.spider.Douban", JarSpec.className("csp_Douban"))

    @Test
    fun cachedJarIsReusedWhileMd5MatchesAndUsedWhenDownloadFails() {
        val jar = zip("classes.dex")
        var downloads = 0
        val first = JarSpec.file("https://h/a.jar", dir, { downloads++; jar }, {})
        assertTrue(first.readBytes().contentEquals(jar))
        val md5 = CatHost.md5Bytes(jar)
        JarSpec.file("https://h/a.jar;md5;$md5", dir, { downloads++; jar }, {})
        assertEquals(1, downloads)
        val offline = JarSpec.file("https://h/a.jar", dir, { throw java.io.IOException("offline") }, {})
        assertEquals(first, offline)
    }

    @Test
    fun imgJarIsExtractedOnDownload() {
        val jar = zip("classes.dex")
        val f = JarSpec.file("img+https://h/x.png", dir, { "GIF89a....".toByteArray() + "AAAAAAAA**".toByteArray() + Base64.getEncoder().encode(jar) }, {})
        assertTrue(JarSpec.hasDex(f))
    }

    /** A jar spider as the jar would ship it, run through the adapter without dex loading. */
    class FakeSpider : Spider() {
        var extend: HashMap<String, String>? = null
        override fun homeContent(filter: Boolean) = """{"class":[{"type_id":"1","type_name":"电影"}]}"""
        override fun categoryContent(tid: String, pg: String, filter: Boolean, extend: HashMap<String, String>): String {
            this.extend = extend; return """{"page":$pg,"pagecount":3,"list":[{"vod_id":"$tid-1","vod_name":"A"}]}"""
        }
        override fun playerContent(flag: String, id: String, vipFlags: List<String>) = """{"parse":0,"url":"$id"}"""
        override fun proxyLocal(params: Map<String, String>): Array<Any> = arrayOf(206, "video/mp4", ByteArrayInputStream("xy".toByteArray()), mapOf("Content-Range" to "bytes 0-1/2"))
    }

    @Test
    fun jarSpiderAdapterCallsSpiderMethods() {
        val fake = FakeSpider()
        val s = JarSpider(fake, null)
        assertEquals("电影", SpiderResult.page(s.home(false), 1).categories.single().name)
        val page = SpiderResult.page(s.category("1", "2", false, mapOf("year" to "2024")), 2)
        assertEquals("1-1", page.videos.single().id)
        assertEquals(3, page.pageCount)
        assertEquals(mapOf("year" to "2024"), fake.extend)
        assertEquals("", s.search("x", false, "1"))
        val r = s.proxy(emptyMap())!!
        assertEquals(206, r.code)
        assertEquals("bytes 0-1/2", r.headers["Content-Range"])
    }

    @Test
    fun proxyFallsBackToStaticProxyMethod() {
        val m = StaticProxy::class.java.getMethod("proxy", Map::class.java)
        val r = JarSpider(object : Spider() {}, m).proxy(mapOf("do" to "x"))!!
        assertEquals("text/plain", r.mime)
        assertNull(JarSpider(object : Spider() {}, null).proxy(emptyMap()))
    }
}

object StaticProxy {
    @JvmStatic fun proxy(params: Map<String, String>): Array<Any> = arrayOf(200, "text/plain", "do=" + params["do"])
}
