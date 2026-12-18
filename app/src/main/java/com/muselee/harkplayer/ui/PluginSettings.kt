package com.muselee.harkplayer.ui

import android.annotation.SuppressLint
import android.webkit.CookieManager
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import coil3.compose.AsyncImage
import com.muselee.harkplayer.data.Site
import com.muselee.harkplayer.log.AppLog
import com.muselee.harkplayer.plugin.PluginManifest
import com.muselee.harkplayer.plugin.PluginSetting
import com.muselee.harkplayer.plugin.Plugins
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/** Settings and login for each installed JS plugin (declared `settings`, `permissions.login`). */
@Composable
fun PluginSettings(sites: List<Site>) {
    val plugins = sites.filter { it.type == Site.PLUGIN }.mapNotNull { Plugins.manifest(it.api) }
    if (plugins.isEmpty()) return
    Text("JS 插件", style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = 16.dp))
    plugins.forEach { m ->
        Column(verticalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.padding(top = 8.dp)) {
            Text("${m.name}  v${m.version}（${m.type}）", style = MaterialTheme.typography.bodyMedium)
            PluginOptions(m)
        }
    }
}

/** One plugin's declared settings and its login (插件 page → ··· → 设置与登录). */
@Composable
fun PluginOptions(m: PluginManifest) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        m.settings.forEach { SettingField(m, it) }
        if (m.login) PluginLogin(m)
    }
}

@Composable
private fun SettingField(m: PluginManifest, s: PluginSetting) {
    var value by remember(m.id, s.key) { mutableStateOf(Plugins.settings(m.id)[s.key] ?: s.default) }
    fun save(v: String) { value = v; Plugins.setSetting(m.id, s.key, v) }
    if (s.type == "select" && s.options.isNotEmpty()) {
        var open by remember { mutableStateOf(false) }
        Box {
            OutlinedButton(onClick = { open = true }, modifier = Modifier.fillMaxWidth()) { Text("${s.name}：${value.ifEmpty { "默认" }}") }
            DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
                s.options.forEach { o -> DropdownMenuItem(text = { Text(o) }, onClick = { open = false; save(o) }) }
            }
        }
        return
    }
    OutlinedTextField(
        value = value, onValueChange = ::save, singleLine = true, label = { Text(s.name) },
        visualTransformation = if (s.type == "secret") PasswordVisualTransformation() else androidx.compose.ui.text.input.VisualTransformation.None,
        modifier = Modifier.fillMaxWidth(),
    )
}

/** Web login (loginUrl in a WebView, cookies copied into the plugin's own jar) and/or the plugin's QR login. */
@Composable
private fun PluginLogin(m: PluginManifest) {
    val scope = rememberCoroutineScope()
    var status by remember(m.id) { mutableStateOf(if (Plugins.host(m.id).hasCookies()) "已保存登录信息" else "未登录") }
    var web by remember { mutableStateOf(false) }
    var qr by remember { mutableStateOf<Pair<String?, String?>?>(null) } // (qrUrl, qrImage)
    var hasQr by remember(m.id) { mutableStateOf(false) }
    LaunchedEffect(m.id) {
        hasQr = Plugins.has(m.id, "authQrStart")
        if (Plugins.has(m.id, "accountProfile")) runCatching { Plugins.call(m.id, "accountProfile") }.onSuccess { p ->
            if (p.str("loggedIn") == "true") status = "已登录：${p.str("nickname") ?: p.str("id").orEmpty()}"
        }
    }
    Text(status, style = MaterialTheme.typography.bodySmall)
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        if (m.loginUrl != null) OutlinedButton(onClick = { web = true }) { Text("网页登录") }
        if (hasQr) OutlinedButton(onClick = {
            scope.launch {
                runCatching {
                    val start = Plugins.call(m.id, "authQrStart")
                    qr = start.str("qrUrl") to start.str("qrImage")
                    val token = start.str("token").orEmpty()
                    val extra = start["extra"]
                    val until = System.currentTimeMillis() + ((start.str("expiresIn")?.toDoubleOrNull() ?: 180.0) * 1000).toLong()
                    while (System.currentTimeMillis() < until) {
                        delay(2000)
                        val arg = mutableMapOf<String, JsonElement>("token" to JsonPrimitive(token))
                        extra?.let { arg["extra"] = it }
                        val st = Plugins.call(m.id, "authQrPoll", arg).str("status")
                        if (st == "confirmed") { status = "已登录"; break }
                        if (st == "expired" || st == "failed") { status = "二维码登录失败：$st"; break }
                    }
                }.onFailure { status = "扫码登录失败：${it.message}" }
                qr = null
            }
        }) { Text("扫码登录") }
        OutlinedButton(onClick = {
            scope.launch {
                if (Plugins.has(m.id, "accountLogout")) runCatching { Plugins.call(m.id, "accountLogout") }
                Plugins.host(m.id).clearCookies(); status = "未登录"
            }
        }) { Text("退出登录") }
    }
    qr?.let { (url, image) ->
        if (url != null) Image(remember(url) { qrBitmap(url) }.asImageBitmap(), "登录二维码", Modifier.size(220.dp))
        else if (image != null) AsyncImage(model = image, contentDescription = "登录二维码", modifier = Modifier.size(220.dp))
        Text("用对应 App 扫码确认登录", style = MaterialTheme.typography.bodySmall)
    }
    if (web && m.loginUrl != null) {
        AlertDialog(
            onDismissRequest = { web = false },
            confirmButton = {
                TextButton(onClick = {
                    web = false
                    status = if (importWebCookies(m)) "已保存登录信息" else "没有拿到登录 Cookie"
                }) { Text("完成登录") }
            },
            dismissButton = { TextButton(onClick = { web = false }) { Text("取消") } },
            title = { Text("登录 ${m.name}") },
            text = { LoginWebView(m.loginUrl) },
        )
    }
}

/** Copies the WebView's cookies for the plugin's declared hosts into its jar, then clears them from the shared WebView store. */
private fun importWebCookies(m: PluginManifest): Boolean {
    val cm = CookieManager.getInstance()
    val host = Plugins.host(m.id)
    val urls = (m.http.rules.map { "https://${it.suffix}/" } + m.loginUrl.orEmpty()).filter { it.isNotEmpty() }.distinct()
    var any = false
    urls.forEach { u -> cm.getCookie(u)?.takeIf { it.isNotBlank() }?.let { host.importCookies(u, it); any = true } }
    cm.removeAllCookies(null); cm.flush()
    AppLog.i("Plugin", "${m.name}：网页登录${if (any) "已保存 Cookie" else "没有拿到 Cookie"}")
    return any
}

@SuppressLint("SetJavaScriptEnabled")
@Composable
private fun LoginWebView(url: String) {
    AndroidView(modifier = Modifier.fillMaxWidth().height(480.dp), factory = { ctx ->
        // Start from an empty cookie store so one plugin's login never leaks into another's jar.
        CookieManager.getInstance().apply { setAcceptCookie(true); removeAllCookies(null) }
        WebView(ctx).apply {
            CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            webViewClient = WebViewClient()
            loadUrl(url)
        }
    })
}

private fun kotlinx.serialization.json.JsonObject.str(k: String) = (this[k] as? JsonPrimitive)?.contentOrNull
