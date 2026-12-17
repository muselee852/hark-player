package com.muselee.harkplayer.plugin

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class ModuleScriptTest {
    @Test fun defaultExportBecomesGlobal() {
        val s = PluginRuntime.moduleToScript("const P = { home() {} };\nexport default P;\n")
        assertTrue(s.contains("globalThis.__plugin = P;"))
        assertFalse(s.contains("export"))
    }

    @Test fun namedExportsBecomeLocals() {
        val s = PluginRuntime.moduleToScript("export async function a() {}\nexport const b = 1;\nexport default { a };")
        assertTrue(s.contains("\nasync function a()"))
        assertTrue(s.contains("\nconst b = 1;"))
    }

    @Test fun importsAndMissingDefaultAreRejected() {
        for (src in listOf("import x from './x.js';\nexport default {};", "const a = 1;")) {
            try { PluginRuntime.moduleToScript(src); fail(src) } catch (e: PluginException) { assertEquals("E_INSTALL", e.code) }
        }
    }
}
