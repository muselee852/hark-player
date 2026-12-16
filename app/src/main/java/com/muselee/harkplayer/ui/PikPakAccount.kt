package com.muselee.harkplayer.ui

import android.annotation.SuppressLint
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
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
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.muselee.harkplayer.data.PikPak
import com.muselee.harkplayer.log.AppLog
import kotlinx.coroutines.launch

/** One PikPak login used by every entry (shares, references, magnets). */
@Composable
fun PikPakAccount() {
    val scope = rememberCoroutineScope()
    var loggedIn by remember { mutableStateOf(PikPak.loggedIn) }
    var user by remember { mutableStateOf(PikPak.username) }
    var pass by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var msg by remember { mutableStateOf<String?>(null) }
    var verifyUrl by remember { mutableStateOf<String?>(null) }

    fun doLogin(captcha: String? = null) = scope.launch {
        busy = true; msg = null
        runCatching { PikPak.login(user.trim(), pass, captcha) }
            .onSuccess { r ->
                when (r) {
                    is PikPak.LoginResult.Ok -> { loggedIn = true; pass = "" }
                    is PikPak.LoginResult.NeedVerify -> verifyUrl = r.url
                }
            }
            .onFailure { msg = "登录失败：${it.message}"; AppLog.e("PikPak", "登录失败", it) }
        busy = false
    }

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("PikPak 账号（所有入口共用）", style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = 16.dp))
        if (loggedIn) {
            Text("已登录：${PikPak.username}", style = MaterialTheme.typography.bodyMedium)
            Text("分享视频会临时秒存到网盘取完整地址，播放/下载结束后自动彻底删除；“引用保存”只在本机记一条记录。",
                style = MaterialTheme.typography.bodySmall)
            OutlinedButton(onClick = { PikPak.logout(); loggedIn = false }) { Text("退出登录") }
        } else {
            OutlinedTextField(value = user, onValueChange = { user = it }, singleLine = true, label = { Text("邮箱 / 手机号") },
                modifier = Modifier.fillMaxWidth())
            OutlinedTextField(value = pass, onValueChange = { pass = it }, singleLine = true, label = { Text("密码") },
                visualTransformation = PasswordVisualTransformation(), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                modifier = Modifier.fillMaxWidth())
            Button(enabled = !busy && user.isNotBlank() && pass.isNotBlank(), onClick = { doLogin() }, modifier = Modifier.fillMaxWidth()) {
                Text(if (busy) "登录中…" else "登录")
            }
            Text("账号密码只保存在本机，只发给 PikPak 官方服务器。", style = MaterialTheme.typography.bodySmall)
        }
        msg?.let { Text(it, color = MaterialTheme.colorScheme.error) }
    }

    verifyUrl?.let { url ->
        AlertDialog(onDismissRequest = { verifyUrl = null }, confirmButton = {}, dismissButton = { TextButton(onClick = { verifyUrl = null }) { Text("取消") } },
            title = { Text("PikPak 人机验证") },
            text = { CaptchaWebView(url) { token -> verifyUrl = null; doLogin(token) } })
    }
}

/** Shows PikPak's verification page; it finishes by redirecting to xlaccsdk01://…?captcha_token=… */
@SuppressLint("SetJavaScriptEnabled")
@Composable
private fun CaptchaWebView(url: String, onToken: (String) -> Unit) {
    AndroidView(modifier = Modifier.fillMaxWidth().height(460.dp), factory = { ctx ->
        WebView(ctx).apply {
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            webViewClient = object : WebViewClient() {
                override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                    val u = request.url
                    if (u.scheme == "xlaccsdk01") {
                        u.getQueryParameter("captcha_token")?.let(onToken)
                        return true
                    }
                    return false
                }
            }
            loadUrl(url)
        }
    })
}

