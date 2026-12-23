package com.muselee.harkplayer.player

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.SurfaceHolder
import android.view.SurfaceView
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.muselee.harkplayer.log.AppLog
import dev.jdtech.mpv.MPVLib

/**
 * mpv core (libmpv + FFmpeg, MediaCodec hardware decoding). Used for local files and Blu-ray remuxes
 * (MKV / M2TS / TS, HEVC 10-bit, Dolby TrueHD / DTS-HD, PGS subtitles) where it is stronger than ExoPlayer.
 * Controls, gestures and episodes come from [BasePlayerActivity].
 */
class MpvPlayerActivity : BasePlayerActivity(), MPVLib.EventObserver, SurfaceHolder.Callback {

    private lateinit var mpv: MPVLib
    private var startMs = 0L
    private val main = Handler(Looper.getMainLooper())
    private var urls: List<String> = emptyList()
    private var titles: List<String> = emptyList()
    private var index = 0
    private var referer = ""
    private var headers: List<String> = emptyList()
    private var paused = false
    private var loaded = false
    /** A file was handed to mpv (else the first surface starts it). */
    private var started = false
    /** Handed over to ExoPlayer: the temp cloud files belong to it now. */
    private var switched = false
    // For [mediaInfo]; updated from observed properties.
    private var vw = 0L
    private var vh = 0L
    private var fps = 0.0
    private var fileSize = 0L
    private var gamma = ""
    /** This file plays with [MpvOptions.VO_DIRECT] (HDR on an HDR screen); mpv draws no subtitles then. */
    private var direct by mutableStateOf(false)
    /** The subtitle shown now is a picture (PGS/DVD), which only the OpenGL path can draw. */
    private var pictureSub = false
    /** Current subtitle line, drawn by the app while [direct]. */
    private var subText by mutableStateOf("")
    private var surfaceOn = false

    override val engineName = "mpv"
    override val isLive = false
    override val internalTitles get() = titles
    override val internalIndex get() = index

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        readIntent()
        if (urls.isEmpty()) { finish(); return }
        tryInit(0)
    }

    /** The previous player (closing) may still hold libmpv for a moment: retry briefly before giving up. */
    private fun tryInit(attempt: Int) {
        if (isFinishing || isDestroyed) return
        if (initMpv()) { startChrome(); return }
        if (attempt < 10) { main.postDelayed({ tryInit(attempt + 1) }, 200); return }
        android.widget.Toast.makeText(this, "mpv 内核正忙，请稍后再试", android.widget.Toast.LENGTH_SHORT).show()
        finish()
    }

    /** Reads every per-video value, so an in-place load never keeps the previous episode's headers. */
    private fun readIntent() {
        val list = intent.getStringArrayExtra(PlayerLauncher.EXTRA_URLS)?.toList()
        index = 0; referer = ""; headers = emptyList(); startMs = 0
        if (list.isNullOrEmpty()) {
            val uri = intent.data
            urls = listOfNotNull(uri?.toString())
            titles = listOf(uri?.lastPathSegment?.substringAfterLast('/') ?: "视频")
            videoTitle = titles[0]
        } else {
            urls = list
            val given = intent.getStringArrayExtra(PlayerLauncher.EXTRA_TITLES)?.toList().orEmpty()
            titles = list.indices.map { given.getOrNull(it)?.takeIf(String::isNotBlank) ?: "第${it + 1}集" }
            index = intent.getIntExtra(PlayerLauncher.EXTRA_INDEX, 0).coerceIn(0, list.lastIndex)
            videoTitle = intent.getStringExtra(PlayerLauncher.EXTRA_NAME).orEmpty()
            headers = intent.getStringArrayExtra(PlayerLauncher.EXTRA_HEADERS)?.toList().orEmpty()
            referer = intent.getStringExtra(PlayerLauncher.EXTRA_REFERER)?.takeIf { it.isNotBlank() }
                ?: headers.firstOrNull { it.startsWith("Referer:", true) }?.substringAfter(':')?.trim().orEmpty()
            startMs = intent.getLongExtra(PlayerLauncher.EXTRA_START_MS, 0)
        }
        episodeTitle = titles.getOrNull(index).orEmpty()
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
            "paused-for-cache" to MPVLib.MpvFormat.MPV_FORMAT_FLAG,
            "width" to MPVLib.MpvFormat.MPV_FORMAT_INT64,
            "height" to MPVLib.MpvFormat.MPV_FORMAT_INT64,
            "file-size" to MPVLib.MpvFormat.MPV_FORMAT_INT64,
            "container-fps" to MPVLib.MpvFormat.MPV_FORMAT_DOUBLE,
            "video-params/gamma" to MPVLib.MpvFormat.MPV_FORMAT_STRING,
            "sub-text" to MPVLib.MpvFormat.MPV_FORMAT_STRING,
        ).forEach { (p, f) -> mpv.observeProperty(p, f) }
        applySpeed(speed)
        return true
    }

    private val logObserver = object : MPVLib.LogObserver {
        private var last = ""; private var repeats = 0
        override fun logMessage(prefix: String, level: Int, text: String) {
            // The same line over and over (1,400× "Error decoding audio", buffer overflow notes) pushed everything
            // useful out of the shared log: write it once, then how often it repeated.
            if (prefix == "overflow") return
            val line = "[$prefix] ${text.trimEnd()}"
            if (line == last) { repeats++; return }
            if (repeats > 0) AppLog.w("mpv", "（上一条又重复 $repeats 次）")
            last = line; repeats = 0
            AppLog.w("mpv", line)
        }
    }

    private fun play(i: Int) {
        if (i !in urls.indices) return
        index = i
        started = true
        loaded = false
        episodeTitle = titles.getOrNull(i).orEmpty()
        positionMs = 0; durationMs = 0
        // Spinner until the file is open (as ExoPlayer shows while it buffers), not a bare black box.
        buffering = true
        // Set every request option each time, so one episode's headers never leak into the next.
        mpv.setPropertyString("referrer", referer)
        mpv.setPropertyString("user-agent",
            headers.firstOrNull { it.startsWith("User-Agent:", true) }?.substringAfter(':')?.trim() ?: MpvOptions.USER_AGENT)
        val fields = headers.filterNot { it.startsWith("User-Agent:", true) || it.startsWith("Referer:", true) }
        // shortcut: commas are backslash-escaped for mpv's list syntax; a value with other list metacharacters may still split, switch to the http-header-fields-append option per header when such a header shows up.
        mpv.setPropertyString("http-header-fields", fields.joinToString(",") { it.replace(",", "\\,") })
        // "start" applies to every loadfile, so it is used once for the handover position and then cleared.
        mpv.setPropertyString("start", if (startMs > 0) "+${startMs / 1000.0}" else "none")
        startMs = 0
        // Encrypted plugin files (红果短剧) carry their key; every other file clears it so it never leaks to the next one.
        runCatching { mpv.setPropertyString("demuxer-lavf-o", PluginPlayback.keyFor(urls[i])?.let { "decryption_key=$it" } ?: "") }
        mpv.setPropertyBoolean("pause", false)
        // Each file decides again: back to the normal path until this one is known to be 4K / HDR.
        pictureSub = false
        undoDirect()
        mpv.command(arrayOf("loadfile", toMpvPath(urls[i])))
        onEpisodeStarted()
    }

    /** content:// URIs from the file picker are handed to mpv as an open file descriptor. */
    private fun toMpvPath(url: String): String {
        if (!url.startsWith("content://")) return url
        return runCatching {
            val pfd = contentResolver.openFileDescriptor(Uri.parse(url), "r")!!
            "fd://${pfd.detachFd()}"
        }.getOrDefault(url)
    }

    override fun reload(old: Intent) {
        cleanupReplaced(old, intent)
        switched = false
        readIntent()
        if (urls.isEmpty()) { finish(); return }
        if (::mpv.isInitialized) play(index)
    }

    // SurfaceHolder.Callback
    override fun surfaceCreated(holder: SurfaceHolder) {
        mpv.attachSurface(holder.surface)
        mpv.setOptionString("force-window", "yes")
        mpv.setPropertyString("vo", if (direct) MpvOptions.VO_DIRECT else MpvOptions.VO)
        surfaceOn = true
        if (!started) play(index)
    }

    override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) {
        mpv.setPropertyString("android-surface-size", "${width}x$height")
    }

    override fun surfaceDestroyed(holder: SurfaceHolder) {
        // Audio keeps going without a picture (后台播放).
        surfaceOn = false
        mpv.setPropertyString("vo", "null")
        mpv.setOptionString("force-window", "no")
        mpv.detachSurface()
    }

    // MPVLib.EventObserver (called on mpv's thread)
    override fun eventProperty(property: String, value: Double) {
        main.post {
            when (property) {
                "time-pos" -> positionMs = (value * 1000).toLong()
                "duration" -> durationMs = (value * 1000).toLong()
                "container-fps" -> { fps = value; updateMediaInfo() }
            }
        }
    }

    override fun eventProperty(property: String, value: Boolean) {
        main.post {
            when (property) {
                "pause" -> { paused = value; playing = loaded && !paused }
                "paused-for-cache" -> buffering = value
            }
        }
    }

    /** Property became unavailable (no file / no video): forget it. */
    override fun eventProperty(property: String) {
        main.post {
            when (property) {
                "width" -> vw = 0
                "height" -> vh = 0
                "file-size" -> fileSize = 0
                "container-fps" -> fps = 0.0
                "video-params/gamma" -> gamma = ""
                "sub-text" -> { subText = ""; return@post }
                else -> return@post
            }
            updateMediaInfo()
        }
    }

    override fun eventProperty(property: String, value: Long) {
        main.post {
            when (property) {
                "width" -> vw = value
                "height" -> vh = value
                "file-size" -> fileSize = value
                else -> return@post
            }
            updateMediaInfo()
        }
    }

    override fun eventProperty(property: String, value: String) {
        if (property == "video-params/gamma") main.post { gamma = value; updateMediaInfo() }
        if (property == "sub-text") main.post { subText = value }
    }

    private fun updateMediaInfo() {
        mediaInfo = MediaInfoText.format(vw.toInt(), vh.toInt(), fps, fileSize, hdr = gamma == "pq" || gamma == "hlg")
        onVideoSize(vw.toInt(), vh.toInt())
        maybeDirect()
    }

    private val hdrScreen by lazy { androidx.core.content.ContextCompat.getDisplayOrDefault(this).isHdr }

    /** Once the video is known to be HDR10 / HLG on an HDR screen (no picture subtitle shown), hand it straight to the screen. */
    private fun maybeDirect() {
        if (direct || !loaded || !::mpv.isInitialized) return
        if (!MpvOptions.wantsDirect(gamma, hdrScreen, pictureSub)) return
        direct = true
        AppLog.i("mpv", "HDR：解码后直接上屏（不再经 GPU 调色）")
        runCatching {
            if (surfaceOn) mpv.setPropertyString("vo", MpvOptions.VO_DIRECT)
            // A different hwdec value restarts the decoder, so it now feeds the screen directly.
            mpv.setPropertyString("hwdec", "mediacodec")
        }.onFailure { AppLog.w("mpv", "直接上屏失败，继续用原方式：${it.message}") }
    }

    /** Back to the normal (OpenGL) path: next file, or a picture subtitle was picked. */
    private fun undoDirect() {
        if (!direct) return
        direct = false
        subText = ""
        runCatching {
            mpv.setPropertyString("hwdec", MpvOptions.HWDEC)
            if (surfaceOn) mpv.setPropertyString("vo", MpvOptions.VO)
        }
    }

    /** Selects a Chinese subtitle when mpv's language-tag pick landed on another one; logs the track list. */
    private fun pickChineseSub() {
        fun s(p: String) = runCatching { mpv.getPropertyString(p) }.getOrNull().orEmpty()
        val n = s("track-list/count").toIntOrNull() ?: return
        val subs = (0 until n).filter { s("track-list/$it/type") == "sub" }.map {
            MpvOptions.SubTrack(s("track-list/$it/id"), s("track-list/$it/lang"), s("track-list/$it/title"), s("track-list/$it/selected") == "yes")
        }
        if (subs.isEmpty()) return
        AppLog.i("mpv", "字幕：" + subs.joinToString("；") { "${it.id} ${it.lang.ifEmpty { "无语言" }} ${it.title}${if (it.selected) "（当前）" else ""}" })
        MpvOptions.chineseSubToSelect(subs)?.let { id -> runCatching { mpv.setPropertyString("sid", id) }; AppLog.i("mpv", "改用中文字幕 $id") }
    }

    /** True when the selected subtitle track is a picture (PGS/DVD). */
    private fun selectedSubIsPicture(): Boolean {
        fun s(p: String) = runCatching { mpv.getPropertyString(p) }.getOrNull().orEmpty()
        val n = s("track-list/count").toIntOrNull() ?: return false
        return (0 until n).any { s("track-list/$it/type") == "sub" && s("track-list/$it/selected") == "yes" &&
            MpvOptions.isPictureSubtitle(s("track-list/$it/codec")) }
    }

    override fun event(eventId: Int) {
        if (eventId == MPVLib.MpvEvent.MPV_EVENT_PLAYBACK_RESTART) PlayTiming.end("mpv 开始播放")
        if (eventId == MPVLib.MpvEvent.MPV_EVENT_FILE_LOADED) {
            main.post {
                loaded = true; playing = !paused; error = null; buffering = false
                pickChineseSub()
                pictureSub = selectedSubIsPicture()
                maybeDirect()
            }
            PlayTiming.mark("mpv 打开文件")
            main.postDelayed({ runCatching { refreshInfo(); AppLog.i("mpv", "开始播放 $videoTitle $episodeTitle\n$info") } }, 1500)
        }
    }

    override fun eventEndFile(reason: Int, error: Int) {
        main.post {
            // reason 0 = EOF, 2 = stopped (replaced by the next loadfile), 4 = ERROR (mpv_end_file_reason)
            when (reason) {
                4 -> {
                    loaded = false; playing = false; buffering = false
                    AppLog.e("mpv", "播放失败 错误码 $error：${urls.getOrNull(index)?.take(150)}")
                    showError("mpv 错误 $error")
                }
                0 -> { loaded = false; playing = false; buffering = false; onEpisodeFinished() }
            }
        }
    }

    override fun refreshInfo() {
        if (!::mpv.isInitialized) return
        fun s(p: String) = runCatching { mpv.getPropertyString(p) }.getOrNull().orEmpty()
        val w = s("video-params/w"); val h = s("video-params/h")
        val fps = runCatching { mpv.getPropertyDouble("container-fps") }.getOrNull()
        val vbr = runCatching { mpv.getPropertyDouble("video-bitrate") }.getOrNull()
        val drops = s("frame-drop-count").ifBlank { "0" }
        info = buildString {
            append("内核 mpv")
            append("\n视频 ${w}x$h")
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

    // ---- BasePlayerActivity ----
    override fun playIndex(i: Int) = play(i)

    override fun applyPlaying(play: Boolean) {
        if (!::mpv.isInitialized) return
        mpv.setPropertyBoolean("pause", !play)
    }

    override fun seekTo(ms: Long) {
        if (::mpv.isInitialized) mpv.command(arrayOf("seek", (ms / 1000.0).toString(), "absolute"))
    }

    override fun applySpeed(s: Float) {
        if (::mpv.isInitialized) mpv.setPropertyDouble("speed", s.toDouble())
    }

    override fun applyAspect(mode: AspectMode) {
        if (!::mpv.isInitialized) return
        // 16:9 / 4:3 force the picture's shape (the box around the surface has that shape too); 拉伸 drops the aspect.
        runCatching {
            mpv.setPropertyString("keepaspect", if (mode.engine == AspectMode.Fill.STRETCH && mode.ratio == null) "no" else "yes")
            mpv.setPropertyString("video-aspect-override", when (mode) {
                AspectMode.R16_9 -> "16:9"
                AspectMode.R4_3 -> "4:3"
                else -> "no"
            })
            mpv.setPropertyDouble("panscan", if (mode.engine == AspectMode.Fill.CROP) 1.0 else 0.0)
        }.onFailure { AppLog.w("mpv", "画面比例设置失败：${it.message}") }
    }

    override fun retry() {
        if (!::mpv.isInitialized) return
        startMs = positionMs
        play(index)
    }

    override fun switchEngine() {
        switched = true
        PlayerLauncher.playlist(
            this, videoTitle, titles, urls, index, mpv = false,
            referer = referer.ifBlank { null },
            tempIds = intent.getStringArrayExtra(PlayerLauncher.EXTRA_TEMP_IDS)?.toList().orEmpty(),
            headers = headers.associate { it.substringBefore(':').trim() to it.substringAfter(':').trim() },
            startMs = positionMs,
            forceExo = true,
            keepSession = sessionMode,
        )
        finishQuietly()
    }

    override fun cycleAudio() {
        if (!::mpv.isInitialized) return
        mpv.command(arrayOf("cycle", "audio"))
        flash("已切换音轨")
    }

    override fun cycleSubtitle() {
        if (!::mpv.isInitialized) return
        mpv.command(arrayOf("cycle", "sub"))
        flash("已切换字幕")
        // A picture subtitle can only be drawn on the normal path; a text one is drawn by the app on the direct path.
        main.postDelayed({
            pictureSub = selectedSubIsPicture()
            if (pictureSub) undoDirect() else maybeDirect()
        }, 300)
    }

    @Composable
    override fun VideoSurface(modifier: Modifier) {
        Box(modifier) {
            AndroidView(
                modifier = Modifier.fillMaxSize(),
                factory = { ctx -> SurfaceView(ctx).apply { holder.addCallback(this@MpvPlayerActivity) } },
            )
            // On the direct path mpv cannot draw subtitles, so the current line is drawn here (plain text, no ASS styling).
            if (direct && subText.isNotBlank()) {
                Text(subText, Modifier.align(Alignment.BottomCenter).padding(horizontal = 24.dp, vertical = 28.dp),
                    style = TextStyle(color = Color.White, fontSize = 18.sp, textAlign = TextAlign.Center,
                        shadow = Shadow(Color.Black, blurRadius = 6f)))
            }
        }
    }

    override fun onDestroy() {
        // Stop mpv's events first, then drop what they already posted, then destroy (no call after destroy()).
        if (::mpv.isInitialized) {
            mpv.removeLogObserver(logObserver)
            mpv.removeObserver(this)
        }
        main.removeCallbacksAndMessages(null)
        if (!switched) cleanupTemp(intent)
        if (::mpv.isInitialized) mpv.destroy()
        super.onDestroy()
    }
}
