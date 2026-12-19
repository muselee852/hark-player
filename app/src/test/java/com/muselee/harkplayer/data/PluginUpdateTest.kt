package com.muselee.harkplayer.data

import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class PluginUpdateTest {
    @get:Rule val tmp = TemporaryFolder()

    @Test
    fun failedDownloadKeepsTheOldCopy() {
        val f = tmp.newFile("a.jar").apply { writeText("old") }
        assertThrows(Exception::class.java) { PluginUpdate.replaceIfOk(f, { error("network down") }) }
        assertEquals("old", f.readText())
        assertFalse(File(f.path + ".new").exists())
    }

    @Test
    fun invalidDownloadKeepsTheOldCopy() {
        val f = tmp.newFile("b.jar").apply { writeText("old") }
        assertThrows(Exception::class.java) { PluginUpdate.replaceIfOk(f, { "not a jar".toByteArray() }, valid = { false }) }
        assertEquals("old", f.readText())
    }

    @Test
    fun goodDownloadReplacesEvenAReadOnlyOldCopy() {
        val f = tmp.newFile("c.jar").apply { writeText("old"); setReadOnly() }
        PluginUpdate.replaceIfOk(f, { "new".toByteArray() })
        assertEquals("new", f.readText())
    }

    @Test
    fun oneFailingTaskDoesNotStopTheOthers() = runTest {
        val done = mutableListOf<Int>()
        val r = PluginUpdate.runAll(listOf(UpdateTask("a") {}, UpdateTask("b") { error("x") }, UpdateTask("c") {}), concurrency = 1) { done += it }
        assertEquals(2, r.ok)
        assertEquals(listOf("b"), r.failed)
        assertEquals("已更新 2 个，失败 1 个", r.summary)
        assertEquals(listOf(1, 2, 3), done)
    }

    @Test
    fun missingSaysWhyEachListedPluginIsNotShown() {
        val plugins = listOf("A" to "com.a", "B" to "com.a", "C" to null, "D" to "com.d", "E" to "com.e", "F" to "com.f")
        val m = PluginUpdate.missing(plugins, shownKeys = setOf("plugin:com.a", "plugin:com.f"), removed = setOf("plugin:com.d"))
        assertEquals(listOf("B", "C", "D", "E"), m.map { it.first })
        assertEquals("和「A」是同一个插件，只显示一个", m[0].second)
        assertEquals("你在插件页删过", m[2].second)
    }
}
