package com.muselee.harkplayer.ui

import android.annotation.SuppressLint
import android.os.Bundle
import android.webkit.CookieManager
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.muselee.harkplayer.download.DownloadCenter
import com.muselee.harkplayer.download.HlsSource
import com.muselee.harkplayer.download.HttpSource
import com.muselee.harkplayer.download.MediaSource
import com.muselee.harkplayer.download.Sources
import com.muselee.harkplayer.log.AppLog
import com.muselee.harkplayer.player.PlayerLauncher
import com.muselee.harkplayer.ui.theme.AppTheme

/** Built-in browser that sniffs video addresses (m3u8 / mp4 / mkv …) requested by a web page. */
class SniffActivity : ComponentActivity() {
    data class Found(val url: String, val headers: Map<String, String>, val pageTitle: String) {
        val isHls get() = Sources.isHls(url)
        val type get() = if (isHls) "m3u8" else url.substringBefore('?').substringAfterLast('.', "视频").take(5)
        val name get() = pageTitle.ifBlank { url.substringBefore('?').substringAfterLast('/') }.take(80) + if (isHls) ".m3u8" else "." + type
        fun source(): MediaSource = if (isHls) HlsSource(url, headers) else HttpSource(url, headers)
    }

    private val found = mutableStateListOf<Found>()
    /** Opened for a 解析 / spider play page: play the first video found and close. */
    private var autoplayTitle: String? = null
    @Volatile private var played = false
    private val address = mutableStateOf("")
    private var web: WebView? = null

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        setContent {
            AppTheme {
                Surface(Modifier.fillMaxSize()) {
                    Column(Modifier.fillMaxSize().safeDrawingPadding()) {
                        BackHandler { if (web?.canGoBack() == true) web?.goBack() else finish() }
                        Row(Modifier.padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
                            OutlinedTextField(value = address.value, onValueChange = { address.value = it }, singleLine = true,
                                placeholder = { Text("输入网址") }, modifier = Modifier.weight(1f))
                            Button(onClick = { load(address.value) }, modifier = Modifier.padding(start = 8.dp)) { Text("打开") }
                        }
                        AndroidView(factory = { ctx -> WebView(ctx).apply { setup(this); web = this; startAutoplay(this) } }, modifier = Modifier.weight(1f).fillMaxWidth())
                        Column(Modifier.fillMaxWidth().heightIn(max = 280.dp).padding(8.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text("嗅探到 ${found.size} 个视频", style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
                                if (found.isNotEmpty()) TextButton(onClick = {
                                    DownloadCenter.enqueueAll(this@SniffActivity, found.map { it.name to it.source() })
                                    toast(this@SniffActivity, "已加入 ${found.size} 个下载")
                                }) { Text("一键下载") }
                            }
                            LazyColumn(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                items(found, key = { it.url }) { f ->
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Column(Modifier.weight(1f)) {
                                            Text("[${f.type}] ${f.pageTitle}", maxLines = 1, overflow = TextOverflow.Ellipsis)
                                            Text(f.url, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall)
                                        }
                                        TextButton(onClick = {
                                            PlayerLauncher.playlist(this@SniffActivity, "", listOf(f.pageTitle), listOf(f.url), 0,
                                                referer = f.headers["Referer"])
                                        }) { Text("播放") }
                                        TextButton(onClick = { DownloadCenter.enqueue(this@SniffActivity, f.name, f.source()); toast(this@SniffActivity, "已加入下载") }) { Text("下载") }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    private fun load(input: String) {
        val t = input.trim().ifEmpty { return }
        val url = if (t.startsWith("http://") || t.startsWith("https://")) t else "https://$t"
        found.clear()
        web?.loadUrl(url)
        AppLog.i("Sniff", "打开 $url")
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun setup(w: WebView) {
        w.settings.javaScriptEnabled = true
        w.settings.domStorageEnabled = true
        w.settings.mediaPlaybackRequiresUserGesture = false
        CookieManager.getInstance().setAcceptThirdPartyCookies(w, true)
        val ua = w.settings.userAgentString
        w.webViewClient = object : WebViewClient() {
            override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? {
                val url = request.url.toString()
                if (isVideo(url)) {
                    val page = runOnUiThreadResult("" to "") { view.url.orEmpty() to view.title.orEmpty() }
                    val headers = buildMap {
                        put("User-Agent", ua)
                        if (page.first.isNotEmpty()) put("Referer", page.first)
                        CookieManager.getInstance().getCookie(url)?.let { put("Cookie", it) }
                        request.requestHeaders["Origin"]?.let { put("Origin", it) }
                    }
                    runOnUiThread {
                        if (found.none { it.url == url }) {
                            found += Found(url, headers, page.second)
                            AppLog.i("Sniff", "嗅探到 $url")
                        }
                        val title = autoplayTitle
                        if (title != null && !played) {
                            played = true
                            PlayerLauncher.playlist(this@SniffActivity, title, listOf(title), listOf(url), 0, headers = headers)
                            finish()
                        }
                    }
                }
                return null
            }

            override fun onPageFinished(view: WebView, url: String) { address.value = url }
        }
        w.loadUrl("about:blank")
    }

    private fun startAutoplay(w: WebView) {
        val url = intent.getStringExtra(EXTRA_URL) ?: return
        autoplayTitle = intent.getStringExtra(EXTRA_TITLE).orEmpty().ifBlank { "视频" }
        val headers = intent.getStringArrayExtra(EXTRA_HEADERS).orEmpty()
            .associate { it.substringBefore(':').trim() to it.substringAfter(':').trim() }.toMutableMap()
        headers.keys.firstOrNull { it.equals("User-Agent", true) }?.let { w.settings.userAgentString = headers.remove(it) }
        address.value = url
        AppLog.i("Sniff", "解析/嗅探 $url")
        w.loadUrl(url, headers)
        w.postDelayed({ if (!played && !isFinishing) toast(this, "30 秒内没有嗅探到视频，可在页面里点播放试试") }, 30_000)
    }

    private fun <T> runOnUiThreadResult(default: T, block: () -> T): T {
        val latch = java.util.concurrent.CountDownLatch(1)
        var result: T? = null
        runOnUiThread { result = block(); latch.countDown() }
        latch.await(2, java.util.concurrent.TimeUnit.SECONDS)
        return result ?: default
    }

    override fun onDestroy() { web?.destroy(); web = null; super.onDestroy() }

    companion object {
        private const val EXTRA_URL = "sniff_url"
        private const val EXTRA_TITLE = "sniff_title"
        private const val EXTRA_HEADERS = "sniff_headers"

        /** Opens [url] (a 解析 or play page) and plays the first video it loads. */
        fun autoplay(context: android.content.Context, title: String, url: String, headers: Map<String, String>) {
            context.startActivity(android.content.Intent(context, SniffActivity::class.java)
                .putExtra(EXTRA_URL, url).putExtra(EXTRA_TITLE, title)
                .putExtra(EXTRA_HEADERS, headers.map { "${it.key}: ${it.value}" }.toTypedArray()))
        }

        private val VIDEO = Regex("""\.(m3u8|mp4|mkv|flv|webm|mov|m4v|avi|wmv|rmvb|ts\.m3u8)(\?|#|$)""", RegexOption.IGNORE_CASE)
        /** Video addresses only; HLS segments (.ts / .m4s) and images are ignored. */
        fun isVideo(url: String): Boolean {
            if (!url.startsWith("http")) return false
            val path = url.substringBefore('#')
            return VIDEO.containsMatchIn(path.substringBefore('?') + if (path.contains('?')) "?" else "") ||
                path.contains("mime=video", true) || path.contains(".m3u8?", true)
        }
    }
}
