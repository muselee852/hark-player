package com.muselee.harkplayer.player

import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.SurfaceHolder
import android.view.SurfaceView
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.shape.RoundedCornerShape
import com.muselee.harkplayer.ui.theme.Cinema
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import com.muselee.harkplayer.ui.theme.AppTheme
import dev.jdtech.mpv.MPVLib
import com.muselee.harkplayer.log.AppLog
import kotlinx.coroutines.delay

/**
 * mpv core (libmpv + FFmpeg, MediaCodec hardware decoding). Used for local files and Blu-ray remuxes
 * (MKV / M2TS / TS, HEVC 10-bit, Dolby TrueHD / DTS-HD, PGS subtitles) where it is stronger than ExoPlayer.
 */
class MpvPlayerActivity : ComponentActivity(), MPVLib.EventObserver, SurfaceHolder.Callback {

    private lateinit var mpv: MPVLib
    private var startMs = 0L
    private val main = Handler(Looper.getMainLooper())
    private var urls: List<String> = emptyList()
    private var titles: List<String> = emptyList()
    private var index = 0
    private var name = ""
    private var referer = ""
    private var headers: List<String> = emptyList()

    private var position by mutableDoubleStateOf(0.0)
    private var duration by mutableDoubleStateOf(0.0)
    private var paused by mutableStateOf(false)
    private var title by mutableStateOf("")
    private var speed by mutableDoubleStateOf(1.0)
    private var error by mutableStateOf<String?>(null)
    private var info by mutableStateOf("")

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        WindowCompat.getInsetsController(window, window.decorView).apply {
            hide(WindowInsetsCompat.Type.systemBars())
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        }
        readIntent()
        if (urls.isEmpty()) { finish(); return }
        if (!initMpv()) {
            android.widget.Toast.makeText(this, "mpv 内核正忙，请稍后再试", android.widget.Toast.LENGTH_SHORT).show()
            finish(); return
        }

        setContent { AppTheme { Screen() } }
    }

    private fun readIntent() {
        val list = intent.getStringArrayExtra(PlayerLauncher.EXTRA_URLS)?.toList()
        if (list.isNullOrEmpty()) {
            val uri = intent.data ?: return
            urls = listOf(uri.toString())
            titles = listOf(uri.lastPathSegment?.substringAfterLast('/') ?: "视频")
        } else {
            urls = list
            titles = intent.getStringArrayExtra(PlayerLauncher.EXTRA_TITLES)?.toList().orEmpty()
            index = intent.getIntExtra(PlayerLauncher.EXTRA_INDEX, 0).coerceIn(0, list.lastIndex)
            name = intent.getStringExtra(PlayerLauncher.EXTRA_NAME).orEmpty()
            referer = intent.getStringExtra(PlayerLauncher.EXTRA_REFERER).orEmpty()
            headers = intent.getStringArrayExtra(PlayerLauncher.EXTRA_HEADERS)?.toList().orEmpty()
            startMs = intent.getLongExtra(PlayerLauncher.EXTRA_START_MS, 0)
        }
    }

    /** libmpv allows one instance per process; create() returns null while another player still holds it. */
    private fun initMpv(): Boolean {
        mpv = MPVLib.create(applicationContext) ?: return false
        MpvOptions.base(filesDir.path).forEach { (k, v) -> mpv.setOptionString(k, v) }
        // Lets video-sync match the panel's real refresh rate (60/90/120 Hz) for smooth 60fps.
        mpv.setOptionString("display-fps-override", androidx.core.content.ContextCompat.getDisplayOrDefault(this).refreshRate.toString())
        mpv.init()
        mpv.setOptionString("force-window", "no")
        mpv.setOptionString("idle", "yes")
        mpv.addObserver(this)
        mpv.addLogObserver(logObserver)
        mpv.requestLogMessages("warn")
        listOf(
            "time-pos" to MPVLib.MpvFormat.MPV_FORMAT_DOUBLE,
            "duration" to MPVLib.MpvFormat.MPV_FORMAT_DOUBLE,
            "pause" to MPVLib.MpvFormat.MPV_FORMAT_FLAG,
            "speed" to MPVLib.MpvFormat.MPV_FORMAT_DOUBLE,
        ).forEach { (p, f) -> mpv.observeProperty(p, f) }
        return true
    }

    private val logObserver = object : MPVLib.LogObserver {
        override fun logMessage(prefix: String, level: Int, text: String) {
            AppLog.w("mpv", "[$prefix] ${text.trimEnd()}")
        }
    }

    private fun play(i: Int) {
        index = i
        error = null
        title = listOf(name, titles.getOrNull(i).orEmpty()).filter { it.isNotBlank() }.distinct().joinToString(" · ")
        mpv.setPropertyString("referrer", referer)
        headers.firstOrNull { it.startsWith("User-Agent:", true) }?.let { mpv.setPropertyString("user-agent", it.substringAfter(':').trim()) }
        val fields = headers.filterNot { it.startsWith("User-Agent:", true) || it.startsWith("Referer:", true) }
        // shortcut: commas are backslash-escaped for mpv's list syntax; a value with other list metacharacters may still split, switch to the http-header-fields-append option per header when such a header shows up.
        if (fields.isNotEmpty()) mpv.setPropertyString("http-header-fields", fields.joinToString(",") { it.replace(",", "\\,") })
        // "start" applies to every loadfile, so it is used once for the handover position and then cleared.
        mpv.setPropertyString("start", if (startMs > 0) "+${startMs / 1000.0}" else "none")
        startMs = 0
        mpv.command(arrayOf("loadfile", toMpvPath(urls[i])))
    }

    /** content:// URIs from the file picker are handed to mpv as an open file descriptor. */
    private fun toMpvPath(url: String): String {
        if (!url.startsWith("content://")) return url
        return runCatching {
            val pfd = contentResolver.openFileDescriptor(Uri.parse(url), "r")!!
            "fd://${pfd.detachFd()}"
        }.getOrDefault(url)
    }

    // SurfaceHolder.Callback
    override fun surfaceCreated(holder: SurfaceHolder) {
        mpv.attachSurface(holder.surface)
        mpv.setOptionString("force-window", "yes")
        mpv.setPropertyString("vo", MpvOptions.VO)
        if (position == 0.0 && duration == 0.0 && error == null) play(index)
    }

    override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) {
        mpv.setPropertyString("android-surface-size", "${width}x$height")
    }

    override fun surfaceDestroyed(holder: SurfaceHolder) {
        mpv.setPropertyString("vo", "null")
        mpv.setOptionString("force-window", "no")
        mpv.detachSurface()
    }

    // MPVLib.EventObserver (called on mpv's thread)
    override fun eventProperty(property: String, value: Double) {
        main.post {
            when (property) {
                "time-pos" -> position = value
                "duration" -> duration = value
                "speed" -> speed = value
            }
        }
    }

    override fun eventProperty(property: String, value: Boolean) {
        if (property == "pause") main.post { paused = value }
    }

    override fun eventProperty(property: String) {}
    override fun eventProperty(property: String, value: Long) {}
    override fun eventProperty(property: String, value: String) {}

    override fun event(eventId: Int) {
        if (eventId == MPVLib.MpvEvent.MPV_EVENT_FILE_LOADED) {
            main.post { position = 0.0 }
            main.postDelayed({ runCatching { refreshInfo(); AppLog.i("mpv", "开始播放 ${title}\n$info") } }, 1500)
        }
    }

    override fun eventEndFile(reason: Int, error: Int) {
        main.post {
            // reason 0 = EOF, 4 = ERROR (mpv_end_file_reason)
            if (reason == 4) { this.error = "播放失败（mpv 错误 $error）"; AppLog.e("mpv", "播放失败 错误码 $error：${urls.getOrNull(index)?.take(150)}") }
            else if (reason == 0 && index < urls.lastIndex) play(index + 1)
        }
    }

    private fun refreshInfo() {
        fun s(p: String) = runCatching { mpv.getPropertyString(p) }.getOrNull().orEmpty()
        val w = s("video-params/w"); val h = s("video-params/h")
        val fps = runCatching { mpv.getPropertyDouble("container-fps") }.getOrNull()
        val vbr = runCatching { mpv.getPropertyDouble("video-bitrate") }.getOrNull()
        val drops = s("frame-drop-count").ifBlank { "0" }
        info = buildString {
            append("视频 ${w}x$h")
            if (fps != null && fps > 0) append(" @ ${"%.3f".format(fps)}fps")
            if (vbr != null && vbr > 0) append("  ${"%.1f".format(vbr / 1_000_000)} Mbps")
            append("\n编码 ${s("video-codec")}  ${s("video-params/pixelformat")}")
            append("\n解码 ${s("hwdec-current").ifBlank { "no" }.let { if (it == "no") "软解" else "硬解 $it" }}")
            append("\nHDR ${s("video-params/gamma")} ${s("video-params/primaries")}")
            append("\n音频 ${s("audio-codec-name")} ${s("audio-params/channel-count")}声道")
            append("\n容器 ${s("file-format")}  缓存 ${s("demuxer-cache-duration").take(5)}s")
            append("\n丢帧 $drops")
        }
    }

    private fun fmt(sec: Double): String {
        val t = sec.toLong().coerceAtLeast(0)
        return if (t >= 3600) "%d:%02d:%02d".format(t / 3600, t % 3600 / 60, t % 60) else "%02d:%02d".format(t / 60, t % 60)
    }

    @Composable
    private fun Screen() {
        var controls by remember { mutableStateOf(true) }
        var showInfo by remember { mutableStateOf(false) }
        var dragging by remember { mutableStateOf<Float?>(null) }

        LaunchedEffect(showInfo) { while (showInfo) { refreshInfo(); delay(1000) } }
        LaunchedEffect(controls, paused) { if (controls && !paused) { delay(4000); controls = false } }

        Box(Modifier.fillMaxSize().background(Color.Black)) {
            AndroidView(
                modifier = Modifier.fillMaxSize(),
                factory = { ctx -> SurfaceView(ctx).apply { holder.addCallback(this@MpvPlayerActivity) } },
            )
            Box(Modifier.fillMaxSize().clickable(
                interactionSource = remember { MutableInteractionSource() }, indication = null,
            ) { controls = !controls })

            if (controls) {
                Row(Modifier.fillMaxWidth().background(Brush.verticalGradient(listOf(Cinema.Background.copy(alpha = 0.85f), Color.Transparent))).safeDrawingPadding().padding(horizontal = 8.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    TextButton(onClick = { finish() }) { Text("返回", color = Color.White) }
                    Text(title, color = Color.White, fontSize = 15.sp, maxLines = 1, modifier = Modifier.weight(1f))
                    TextButton(onClick = { mpv.command(arrayOf("cycle", "audio")) }) { Text("音轨", color = Color.White) }
                    TextButton(onClick = { mpv.command(arrayOf("cycle", "sub")) }) { Text("字幕", color = Color.White) }
                    TextButton(onClick = {
                        val next = MpvOptions.nextSpeed(speed)
                        mpv.setPropertyDouble("speed", next)
                    }) { Text("${speed}x", color = Color.White) }
                    TextButton(onClick = { mpv.command(arrayOf("cycle-values", "panscan", "0.0", "1.0")) }) {
                        Text("画面", color = Color.White)
                    }
                    TextButton(onClick = { showInfo = !showInfo }) { Text("信息", color = Color.White) }
                }
                Column(Modifier.align(Alignment.BottomCenter).fillMaxWidth().background(Brush.verticalGradient(listOf(Color.Transparent, Cinema.Background.copy(alpha = 0.9f))))
                    .safeDrawingPadding().padding(horizontal = 16.dp)) {
                    Slider(
                        value = dragging ?: if (duration > 0) (position / duration).toFloat() else 0f,
                        onValueChange = { dragging = it },
                        onValueChangeFinished = {
                            dragging?.let { mpv.command(arrayOf("seek", (it * duration).toString(), "absolute")) }
                            dragging = null
                        },
                    )
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        TextButton(onClick = { mpv.command(arrayOf("seek", "-10")) }) { Text("-10s", color = Color.White) }
                        TextButton(onClick = { mpv.command(arrayOf("cycle", "pause")) }) {
                            Text(if (paused) "播放" else "暂停", color = Color.White)
                        }
                        TextButton(onClick = { mpv.command(arrayOf("seek", "30")) }) { Text("+30s", color = Color.White) }
                        if (urls.size > 1) {
                            TextButton(enabled = index < urls.lastIndex, onClick = { play(index + 1) }) {
                                Text("下一集", color = Color.White)
                            }
                        }
                        Text("${fmt(position)} / ${fmt(duration)}", color = Color.White, fontSize = 13.sp,
                            modifier = Modifier.weight(1f))
                    }
                }
            }
            if (showInfo) {
                Text(info, color = Color(0xFF9CFF9C), fontSize = 12.sp,
                    modifier = Modifier.align(Alignment.CenterEnd).padding(12.dp).background(Color(0x99000000)).padding(8.dp))
            }
            error?.let {
                Column(Modifier.align(Alignment.Center).clip(RoundedCornerShape(16.dp)).background(Cinema.Card.copy(alpha = 0.95f)).padding(16.dp)) {
                    Text(it, color = Color.White)
                    TextButton(onClick = { play(index) }) { Text("重试") }
                }
            }
        }
    }

    override fun onPause() {
        super.onPause()
        if (::mpv.isInitialized) mpv.setPropertyBoolean("pause", true)
    }

    override fun onDestroy() {
        cleanupTemp(intent)
        if (::mpv.isInitialized) {
            mpv.removeLogObserver(logObserver)
            mpv.removeObserver(this)
            mpv.destroy()
        }
        super.onDestroy()
    }
}
