package com.muselee.harkplayer.ui

import android.annotation.SuppressLint
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.webkit.CookieManager
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.google.zxing.BarcodeFormat
import com.google.zxing.qrcode.QRCodeWriter
import com.muselee.harkplayer.data.QuarkAccount
import com.muselee.harkplayer.data.QuarkCookies
import com.muselee.harkplayer.log.AppLog
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/** Quark account: QR login (scan with / open in the Quark app), WebView login as fallback, speed settings. */
@Composable
fun QuarkAccountUi() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var loggedIn by remember { mutableStateOf(QuarkAccount.loggedIn) }
    var msg by remember { mutableStateOf<String?>(null) }
    var qr by remember { mutableStateOf<String?>(null) }
    var qrJob by remember { mutableStateOf<Job?>(null) }
    var web by remember { mutableStateOf(false) }

    fun startQr() {
        qrJob?.cancel()
        msg = null
        qrJob = scope.launch {
            runCatching {
                val login = QuarkAccount.QrLogin()
                qr = login.start()
                if (login.await()) { loggedIn = true; qr = null } else { msg = "二维码过期了，点“扫码登录”再来一次"; qr = null }
            }.onFailure { msg = "登录失败：${it.message}"; qr = null; AppLog.e("Quark", "扫码登录失败", it) }
        }
    }

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (loggedIn) {
            Text("已登录：${QuarkAccount.nickname.ifBlank { "夸克用户" }}", style = MaterialTheme.typography.bodyMedium)
            Text("分享视频会临时转存到网盘隐藏目录 .hark_temp 取原画地址，播放/下载结束后自动删除并清出回收站。",
                style = MaterialTheme.typography.bodySmall)
            OutlinedButton(onClick = { QuarkAccount.logout(); loggedIn = false }) { Text("退出登录") }
        } else {
            Button(onClick = { startQr() }, modifier = Modifier.fillMaxWidth()) { Text("扫码登录（用夸克 App）") }
            OutlinedButton(onClick = { web = true }, modifier = Modifier.fillMaxWidth()) { Text("网页登录（备用）") }
            Text("登录后分享视频走原画直链，多线程加速 + 预读缓存；不登录只能用分享预览链接（较慢）。",
                style = MaterialTheme.typography.bodySmall)
        }
        qr?.let { content ->
            val bmp = remember(content) { qrBitmap(content) }
            Image(bmp.asImageBitmap(), contentDescription = "夸克登录二维码", modifier = Modifier.size(220.dp).align(Alignment.CenterHorizontally))
            Text("用另一台手机的夸克 App 扫码；或者本机点下面按钮，在夸克 App 里确认登录。", style = MaterialTheme.typography.bodySmall)
            Button(onClick = {
                val i = Intent(Intent.ACTION_VIEW, Uri.parse(content))
                val quark = Intent(i).setPackage("com.quark.browser")
                runCatching { context.startActivity(quark) }.onFailure { runCatching { context.startActivity(i) } }
            }, modifier = Modifier.fillMaxWidth()) { Text("在本机夸克 App 里确认") }
            TextButton(onClick = { qrJob?.cancel(); qr = null }) { Text("取消") }
        }
        msg?.let { Text(it, color = MaterialTheme.colorScheme.error) }

        var advanced by remember { mutableStateOf(false) }
        TextButton(onClick = { advanced = !advanced }) { Text(if (advanced) "高级 ▴" else "高级 ▾", color = MaterialTheme.colorScheme.onSurfaceVariant) }
        if (advanced) SpeedSettings()
    }

    if (web) {
        AlertDialog(onDismissRequest = { web = false }, confirmButton = {}, dismissButton = { TextButton(onClick = { web = false }) { Text("关闭") } },
            title = { Text("登录夸克网盘网页版") },
            text = {
                QuarkLoginWebView { cookie ->
                    web = false
                    scope.launch {
                        runCatching { QuarkAccount.saveCookie(cookie) }
                            .onSuccess { loggedIn = true }
                            .onFailure { msg = "保存登录失败：${it.message}" }
                    }
                }
            })
    }
}

@Composable
private fun SpeedSettings() {
    var threads by remember { mutableStateOf(QuarkAccount.threads.toString()) }
    var maxThreads by remember { mutableStateOf(QuarkAccount.maxThreads.toString()) }
    var chunk by remember { mutableStateOf(QuarkAccount.chunkMb.toString()) }
    var ahead by remember { mutableStateOf(QuarkAccount.aheadGb.toString()) }
    Text("夸克原画加速（起始线程会自动往上加，遇到 403 自动减）", style = MaterialTheme.typography.bodySmall)
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        @Composable fun field(label: String, value: String, set: (String) -> Unit, save: (Int) -> Unit) =
            OutlinedTextField(value = value, singleLine = true, label = { Text(label) }, modifier = Modifier.weight(1f),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                onValueChange = { v -> set(v.filter(Char::isDigit).take(2)); v.toIntOrNull()?.let(save) })
        field("起始线程", threads, { threads = it }) { QuarkAccount.threads = it.coerceIn(1, 32) }
        field("最多线程", maxThreads, { maxThreads = it }) { QuarkAccount.maxThreads = it.coerceIn(1, 32) }
        field("分块MB", chunk, { chunk = it }) { QuarkAccount.chunkMb = it.coerceIn(1, 64) }
        field("预读GB", ahead, { ahead = it }) { QuarkAccount.aheadGb = it.coerceIn(0, 10) }
    }
}

internal fun qrBitmap(content: String, size: Int = 480): Bitmap {
    val m = QRCodeWriter().encode(content, BarcodeFormat.QR_CODE, size, size)
    val px = IntArray(size * size) { if (m.get(it % size, it / size)) 0xFF000000.toInt() else 0xFFFFFFFF.toInt() }
    return Bitmap.createBitmap(px, size, size, Bitmap.Config.ARGB_8888)
}

/** pan.quark.cn in a desktop-UA WebView; once the login cookie (incl. HttpOnly __pus) appears it is handed over. */
@SuppressLint("SetJavaScriptEnabled")
@Composable
private fun QuarkLoginWebView(onCookie: (String) -> Unit) {
    AndroidView(modifier = Modifier.fillMaxWidth().height(480.dp), factory = { ctx ->
        val cm = CookieManager.getInstance()
        cm.setAcceptCookie(true)
        WebView(ctx).apply {
            cm.setAcceptThirdPartyCookies(this, true)
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            settings.userAgentString = QuarkAccount.WEB_UA
            settings.useWideViewPort = true
            settings.loadWithOverviewMode = true
            var done = false
            webViewClient = object : WebViewClient() {
                override fun onPageFinished(view: WebView, url: String) {
                    val c = listOf("https://pan.quark.cn", "https://drive-pc.quark.cn", "https://quark.cn")
                        .mapNotNull { cm.getCookie(it) }.joinToString("; ")
                    val merged = QuarkCookies.format(QuarkCookies.parse(c))
                    if (!done && QuarkCookies.hasLogin(merged)) { done = true; cm.flush(); onCookie(merged) }
                }
            }
            loadUrl("https://pan.quark.cn/")
        }
    })
}
