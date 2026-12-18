package com.muselee.harkplayer.spider

import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import java.io.File

/**
 * Where ES module imports of a JS spider come from. `assets://js/lib/x.js` (the libraries TVBox apps ship:
 * cheerio, crypto-js, gbk ...) is not bundled here: it is fetched from next to the spider file (drpy repos keep
 * them in the same folder), else from the drpy project's public mirror. `cat.js` (CatVodOpen helper) is built in.
 * Every fetched module is kept on disk and used when the network fails later.
 */
class JsModules(
    private val api: String,
    private val cacheDir: File,
    private val fetch: (String) -> String,
    private val log: (String) -> Unit,
) {
    fun normalize(base: String, name: String): String = when {
        name.startsWith("http://") || name.startsWith("https://") || name.startsWith(ASSETS) -> name
        base.startsWith(ASSETS) -> ASSETS + resolvePath(base.removePrefix(ASSETS), name)
        else -> base.toHttpUrlOrNull()?.resolve(name)?.toString() ?: name
    }

    /** Source of a normalized module name; null (after logging why) when it cannot be had. */
    fun load(name: String): String? {
        if (name == "${ASSETS}js/lib/cat.js") return CAT_JS
        val candidates = if (name.startsWith(ASSETS)) {
            val file = name.substringAfterLast('/')
            listOfNotNull(api.toHttpUrlOrNull()?.resolve(file)?.toString()) + MIRRORS.map { it + file }
        } else listOf(name)
        val cached = File(cacheDir, CatHost.md5(name) + ".js")
        if (name.startsWith(ASSETS) && cached.isFile) return cached.readText()
        for (url in candidates) {
            val text = runCatching { fetch(url) }.getOrNull()
            if (!text.isNullOrBlank() && !text.trimStart().startsWith("<")) {
                runCatching { cacheDir.mkdirs(); cached.writeText(text) }
                return text
            }
        }
        if (cached.isFile) { log("模块 $name 下载失败，使用本地缓存"); return cached.readText() }
        log("✕ 模块 $name 加载失败（试过 ${candidates.size} 个地址）")
        return null
    }

    /**
     * 一键更新插件: re-downloads [name] (the spider file) and overwrites its cached copy only on success.
     * shortcut: `assets://` helper libraries already cached are not refreshed; they rarely change.
     */
    fun refresh(name: String) {
        val text = fetch(name)
        if (text.isBlank() || text.trimStart().startsWith("<")) throw SpiderException("下载的不是 JS 文件")
        com.muselee.harkplayer.data.PluginUpdate.replaceIfOk(File(cacheDir, CatHost.md5(name) + ".js"), { text.toByteArray() })
    }

    companion object {
        const val ASSETS = "assets://"
        val MIRRORS = listOf("https://cdn.jsdelivr.net/gh/hjdhnx/dr_py@main/libs/", "https://raw.githubusercontent.com/hjdhnx/dr_py/main/libs/")

        internal fun resolvePath(base: String, rel: String): String {
            val parts = base.split('/').dropLast(1).toMutableList()
            rel.split('/').forEach { p -> when (p) { ".", "" -> Unit; ".." -> if (parts.isNotEmpty()) parts.removeAt(parts.lastIndex); else -> parts += p } }
            return parts.joinToString("/")
        }

        /** CatVodOpen's `cat.js`: Crypto (crypto-js), load (cheerio) and _ (underscore) re-exported. */
        private val CAT_JS = """
import 'assets://js/lib/crypto-js.js';
import * as cheerio from 'assets://js/lib/cheerio.min.js';
import * as _ from 'assets://js/lib/underscore-esm-min.js';
export const Crypto = globalThis.CryptoJS;
export const load = cheerio.load;
export { _ };
"""
    }
}
