package com.muselee.harkplayer.player

import android.content.res.Configuration
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Fullscreen
import androidx.compose.material.icons.filled.FullscreenExit
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.LockOpen
import androidx.compose.material.icons.filled.MoreHoriz
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay

/*
 * Player controls in the Tencent Video manner: the picture is always on black, so the overlay uses white icons on
 * dark gradients in both app themes; monochrome: progress and selection are white on video, the text colour elsewhere.
 * Landscape: full controls. Portrait: video on top, title / 线路 / 选集 below.
 */

private val OnVideo = Color.White
private val OnVideoMuted = Color.White.copy(alpha = 0.7f)
private val Scrim = Color.Black.copy(alpha = 0.6f)
private val PanelBg = Color(0xE6121212)
/** Tencent-style orange for progress and the selected item. */
private val Accent = Color.White

/** Plain fade (a top-level helper, so it never picks up the Column/Row variant of AnimatedVisibility from an outer scope). */
@Composable
private fun Fade(visible: Boolean, modifier: Modifier, content: @Composable () -> Unit) {
    AnimatedVisibility(visible = visible, modifier = modifier, enter = fadeIn(), exit = fadeOut()) { content() }
}

@Composable
internal fun PlayerScreen(a: BasePlayerActivity) {
    val fullscreen = LocalConfiguration.current.orientation == Configuration.ORIENTATION_LANDSCAPE || a.portraitFull
    var controls by remember { mutableStateOf(true) }
    var panel by remember { mutableStateOf(false) }
    var menuOpen by remember { mutableStateOf(false) }
    var poke by remember { mutableIntStateOf(0) }
    var showInfo by remember { mutableStateOf(false) }

    LaunchedEffect(controls, poke, a.playing, menuOpen, panel) {
        if (controls && a.playing && !menuOpen && !panel) { delay(4000); controls = false }
    }
    LaunchedEffect(showInfo) { while (showInfo) { a.refreshInfo(); delay(1000) } }

    BackHandler {
        when {
            a.locked -> { controls = true; a.flash("屏幕已锁定，点左侧锁解锁") }
            panel -> panel = false
            a.shortDrama -> a.finish()
            fullscreen && (a.portraitCapable || a.portraitFull) -> a.toggleOrientation(fullscreen = true)
            else -> a.finish()
        }
    }

    Box(Modifier.fillMaxSize().background(if (fullscreen || a.pip) Color.Black else MaterialTheme.colorScheme.background)) {
        Column(Modifier.fillMaxSize()) {
            Box(
                (if (fullscreen || a.pip) Modifier.fillMaxSize()
                else if (a.verticalVideo && a.videoRatio > 0f) Modifier.fillMaxWidth().height(verticalBoxHeight(a.videoRatio))
                else Modifier.fillMaxWidth().aspectRatio(16f / 9f))
                    .background(Color.Black),
                contentAlignment = Alignment.Center,
            ) {
                val ratio = a.aspect.ratio
                a.VideoSurface(if (ratio != null) Modifier.aspectRatio(ratio) else Modifier.fillMaxSize())
                if (a.waiting && !a.pip) WaitingCover(a)
                else if (!a.pip) {
                    GestureLayer(a, fullscreen, onTap = { controls = !controls; poke++ })
                    if (a.buffering && a.error == null) CircularProgressIndicator(color = OnVideo, modifier = Modifier.size(40.dp))
                    Fade(controls, Modifier.fillMaxSize()) {
                        if (a.locked) LockOnly(a)
                        else Controls(a, fullscreen, onPanel = { panel = true }, onMenu = { menuOpen = it }, onInfo = { showInfo = !showInfo }, poke = { poke++ })
                    }
                    SkipChip(a, Modifier.align(Alignment.BottomStart)
                        .then(if (fullscreen) Modifier.safeDrawingPadding() else Modifier)
                        .padding(start = 16.dp, bottom = if (fullscreen) 96.dp else 48.dp))
                    if (a.shortDrama) Fade(!controls && !panel, Modifier.align(Alignment.BottomStart)) { ShortDramaInfo(a) { panel = true } }
                    a.indicator?.let { IndicatorPill(it, Modifier.align(Alignment.TopCenter).padding(top = if (fullscreen) 56.dp else 40.dp)) }
                    if (showInfo) InfoBox(a.info, Modifier.align(Alignment.TopEnd).padding(top = 56.dp, end = 12.dp))
                }
                if (!a.pip) {
                    a.switching?.let { SwitchingBox(it) }
                    a.error?.let { ErrorCard(a, it) }
                }
            }
            if (!fullscreen && !a.pip) PortraitPage(a, Modifier.weight(1f))
        }
        if (fullscreen && !a.pip) {
            if (panel) Box(Modifier.fillMaxSize().clickable(remember { MutableInteractionSource() }, null) { panel = false })
            if (a.shortDrama) AnimatedVisibility(panel, enter = slideInVertically { it }, exit = slideOutVertically { it },
                modifier = Modifier.align(Alignment.BottomCenter)) {
                Column(Modifier.fillMaxWidth().fillMaxHeight(0.55f).clip(RoundedCornerShape(topStart = 16.dp, topEnd = 16.dp))
                    .background(PanelBg).safeDrawingPadding().padding(16.dp)) {
                    EpisodeContent(a, dark = true, onPicked = { panel = false })
                }
            } else AnimatedVisibility(panel, enter = slideInHorizontally { it }, exit = slideOutHorizontally { it },
                modifier = Modifier.align(Alignment.CenterEnd)) {
                Column(Modifier.width(360.dp).fillMaxHeight().background(PanelBg).safeDrawingPadding().padding(16.dp)) {
                    EpisodeContent(a, dark = true, onPicked = { panel = false })
                }
            }
        }
    }
}

/** Taps, double-tap, long-press boost, and drags (seek / brightness / volume). */
/** Vertical video on the portrait page: the box takes the picture's own shape, at most 70% of the screen height. */
@Composable
private fun verticalBoxHeight(ratio: Float): androidx.compose.ui.unit.Dp {
    val c = LocalConfiguration.current
    return minOf(c.screenWidthDp / ratio, c.screenHeightDp * 0.7f).dp
}

@Composable
private fun BoxScope.GestureLayer(a: BasePlayerActivity, fullscreen: Boolean, onTap: () -> Unit) {
    val slop = with(LocalDensity.current) { 16.dp.toPx() }
    var kind by remember { mutableStateOf(GestureKind.PENDING) }
    var start by remember { mutableStateOf(Offset.Zero) }
    var total by remember { mutableStateOf(Offset.Zero) }
    var startLevel by remember { mutableStateOf(0f) }
    var startPos by remember { mutableStateOf(0L) }
    var seekTarget by remember { mutableStateOf(0L) }
    Box(
        Modifier.matchParentSize()
            .pointerInput(a.locked) {
                detectTapGestures(
                    onTap = { onTap() },
                    onDoubleTap = { if (!a.locked) a.togglePlay() },
                    onLongPress = { if (!a.locked) a.startBoost() },
                    onPress = { tryAwaitRelease(); a.endBoost() },
                )
            }
            .pointerInput(a.locked, fullscreen, a.shortDrama) {
                detectDragGestures(
                    onDragStart = { o ->
                        start = o; total = Offset.Zero; kind = GestureKind.PENDING
                        startPos = a.positionMs; seekTarget = a.positionMs
                    },
                    onDragEnd = {
                        if (a.shortDrama && (kind == GestureKind.BRIGHTNESS || kind == GestureKind.VOLUME)) {
                            // Short drama: swipe up = next episode, down = previous (like 红果), no brightness / volume.
                            val far = size.height * 0.12f
                            when {
                                total.y < -far -> if (a.hasNext()) a.nextEpisode() else a.flash("已经是最后一集")
                                total.y > far -> if (a.nav.episode > 0) a.previousEpisode() else a.flash("已经是第一集")
                            }
                            kind = GestureKind.PENDING
                            return@detectDragGestures
                        }
                        if (kind == GestureKind.SEEK) { a.seekTo(seekTarget); a.indicator = null }
                        if (kind == GestureKind.BRIGHTNESS || kind == GestureKind.VOLUME) a.flash(a.indicator?.text.orEmpty())
                        kind = GestureKind.PENDING
                    },
                    onDragCancel = { if (kind != GestureKind.PENDING) a.indicator = null; kind = GestureKind.PENDING },
                    onDrag = { change, amount ->
                        if (a.locked || a.boosting) return@detectDragGestures
                        change.consume()
                        total += amount
                        val w = size.width.toFloat(); val h = size.height.toFloat()
                        if (kind == GestureKind.PENDING) {
                            kind = GestureMath.classify(total.x, total.y, start.x, w, slop)
                            // Seeking a live stream makes no sense; vertical drags only in fullscreen-ish areas are fine everywhere.
                            if (kind == GestureKind.SEEK && a.durationMs <= 0) kind = GestureKind.NONE
                            if (kind == GestureKind.BRIGHTNESS) startLevel = a.brightness()
                            if (kind == GestureKind.VOLUME) startLevel = a.volume()
                        }
                        when (kind) {
                            GestureKind.SEEK -> {
                                seekTarget = GestureMath.seekTarget(startPos, total.x, w, a.durationMs)
                                val d = (seekTarget - startPos) / 1000
                                a.indicator = BasePlayerActivity.Indicator(
                                    "${formatTime(seekTarget)} / ${formatTime(a.durationMs)}   ${if (d >= 0) "+" else "-"}${kotlin.math.abs(d)}秒",
                                    if (a.durationMs > 0) seekTarget.toFloat() / a.durationMs else null)
                            }
                            GestureKind.BRIGHTNESS -> if (!a.shortDrama) a.setBrightness(GestureMath.level(startLevel, -total.y, h))
                            GestureKind.VOLUME -> if (!a.shortDrama) a.setVolume(GestureMath.level(startLevel, -total.y, h))
                            else -> {}
                        }
                    },
                )
            },
    )
}

@Composable
private fun Controls(
    a: BasePlayerActivity, fullscreen: Boolean,
    onPanel: () -> Unit, onMenu: (Boolean) -> Unit, onInfo: () -> Unit, poke: () -> Unit,
) {
    Box(Modifier.fillMaxSize()) {
        // ---- top bar ----
        Row(
            Modifier.fillMaxWidth().background(Brush.verticalGradient(listOf(Scrim, Color.Transparent)))
                .then(if (fullscreen) Modifier.safeDrawingPadding() else Modifier).padding(horizontal = 4.dp, vertical = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = { if (fullscreen && a.portraitCapable && !a.shortDrama) a.toggleOrientation(true) else a.finish() }) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, "返回", tint = OnVideo)
            }
            Column(Modifier.weight(1f)) {
                Text(a.videoTitle.ifBlank { a.episodeTitle }, color = OnVideo, fontSize = if (fullscreen) 17.sp else 15.sp,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
                // Drop a raw file extension (".mp4") and hide the line when it only repeats the title (user 12-18).
                val ep = a.episodeTitle.replace(Regex("""\.(mp4|mkv|ts|m3u8|flv|avi|mov|webm|rmvb|wmv|iso)$""", RegexOption.IGNORE_CASE), "").trim()
                // Second line: episode name (when it adds something) + "4K 50帧 26GB" format line (user 12-18).
                val sub = listOf(ep.takeIf { it.isNotBlank() && it != a.videoTitle.trim() }.orEmpty(), a.mediaInfo)
                    .filter { it.isNotBlank() }.joinToString("  ")
                if (fullscreen && sub.isNotEmpty()) {
                    Text(sub, color = OnVideoMuted, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
            if (fullscreen && a.canSwitchLine) TextChip(if (a.isLive) "换源" else "线路") { onPanel() }
            MoreMenu(a, onMenu, onInfo)
        }

        // ---- center play / pause: shown whenever the controls are up, playing or paused (user 12-18) ----
        // Not while loading: the pause button sat on top of the spinner (user 12-19 recording).
        if (!a.buffering || a.error != null) {
            IconButton(onClick = { a.togglePlay(); poke() },
                modifier = Modifier.align(Alignment.Center).size(if (fullscreen) 64.dp else 52.dp).clip(CircleShape).background(Scrim)) {
                Icon(if (a.playing) Icons.Filled.Pause else Icons.Filled.PlayArrow, if (a.playing) "暂停" else "播放",
                    tint = OnVideo, modifier = Modifier.size(36.dp))
            }
        }

        // ---- left: lock (landscape only, like Tencent) ----
        if (fullscreen) {
            IconButton(onClick = { a.locked = true; poke() },
                modifier = Modifier.align(Alignment.CenterStart).safeDrawingPadding().padding(start = 12.dp).clip(CircleShape).background(Scrim)) {
                Icon(Icons.Filled.LockOpen, "锁屏", tint = OnVideo)
            }
        }

        // ---- bottom ----
        Column(
            Modifier.align(Alignment.BottomCenter).fillMaxWidth()
                .background(Brush.verticalGradient(listOf(Color.Transparent, Scrim)))
                .then(if (fullscreen) Modifier.safeDrawingPadding() else Modifier)
                .padding(horizontal = if (fullscreen) 16.dp else 8.dp, vertical = 4.dp),
        ) {
            if (fullscreen) {
                if (a.durationMs > 0) SeekSlider(a, poke, Modifier.fillMaxWidth())
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = { a.togglePlay(); poke() }) {
                        Icon(if (a.playing) Icons.Filled.Pause else Icons.Filled.PlayArrow, "播放/暂停", tint = OnVideo)
                    }
                    if (a.hasNext()) IconButton(onClick = { a.nextEpisode() }) { Icon(Icons.Filled.SkipNext, "下一集", tint = OnVideo) }
                    if (a.durationMs > 0) Text("${formatTime(a.positionMs)} / ${formatTime(a.durationMs)}", color = OnVideo, fontSize = 13.sp)
                    else if (a.isLive) Text("直播", color = OnVideo, fontSize = 13.sp)
                    Spacer(Modifier.weight(1f))
                    Row(Modifier.horizontalScroll(rememberScrollState()), verticalAlignment = Alignment.CenterVertically) {
                        EngineChip(a)
                        AspectChip(a, onMenu)
                        if (!a.isLive) SpeedChip(a, onMenu)
                        if (a.nav.episodes.size > 1) TextChip("选集", bold = true) { onPanel() }
                    }
                }
            } else {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (a.durationMs > 0) {
                        Text(formatTime(a.positionMs), color = OnVideo, fontSize = 12.sp)
                        SeekSlider(a, poke, Modifier.weight(1f).padding(horizontal = 6.dp))
                        Text(formatTime(a.durationMs), color = OnVideo, fontSize = 12.sp)
                    } else {
                        // Unknown length: "直播" only for real live streams (a VOD still loading shows nothing).
                        if (a.isLive) Text("直播", color = OnVideo, fontSize = 12.sp, modifier = Modifier.padding(start = 8.dp))
                        Spacer(Modifier.weight(1f))
                    }
                    IconButton(onClick = { a.toggleOrientation(fullscreen = false) }) { Icon(Icons.Filled.Fullscreen, "全屏", tint = OnVideo) }
                }
            }
        }
        if (fullscreen && !a.shortDrama) {
            IconButton(onClick = { a.toggleOrientation(fullscreen = true) },
                modifier = Modifier.align(Alignment.CenterEnd).safeDrawingPadding().padding(end = 12.dp).clip(CircleShape).background(Scrim)) {
                Icon(Icons.Filled.FullscreenExit, "竖屏", tint = OnVideo)
            }
        }
    }
}

@Composable
private fun SeekSlider(a: BasePlayerActivity, poke: () -> Unit, modifier: Modifier) {
    var dragging by remember { mutableStateOf<Float?>(null) }
    Slider(
        value = dragging ?: if (a.durationMs > 0) (a.positionMs.toFloat() / a.durationMs).coerceIn(0f, 1f) else 0f,
        onValueChange = { dragging = it; poke() },
        onValueChangeFinished = { dragging?.let { a.seekTo((it * a.durationMs).toLong()) }; dragging = null },
        colors = SliderDefaults.colors(
            thumbColor = OnVideo,
            activeTrackColor = Accent,
            inactiveTrackColor = Color.White.copy(alpha = 0.3f),
        ),
        modifier = modifier.height(28.dp),
    )
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun TextChip(text: String, bold: Boolean = false, selected: Boolean = false, onLongClick: (() -> Unit)? = null, onClick: () -> Unit) {
    Text(
        text,
        color = OnVideo,
        fontSize = 14.sp,
        fontWeight = if (bold || selected) FontWeight.SemiBold else FontWeight.Normal,
        maxLines = 1,
        modifier = Modifier.clip(MaterialTheme.shapes.small)
            .combinedClickable(onLongClick = onLongClick, onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 10.dp),
    )
}

@Composable
private fun EngineChip(a: BasePlayerActivity) {
    TextChip(a.engineName) { a.switchEngine() }
}

/** 跳过片头 / 跳过片尾 · 下一集: shown 2 s, fades out by itself; tap to accept. */
@Composable
private fun SkipChip(a: BasePlayerActivity, modifier: Modifier) {
    var last by remember { mutableStateOf(SkipPrompt.INTRO) }
    a.skipPrompt?.let { last = it }
    AnimatedVisibility(a.skipPrompt != null, modifier = modifier, enter = fadeIn(), exit = fadeOut()) {
        Text(last.label, color = OnVideo, fontSize = 14.sp, maxLines = 1,
            modifier = Modifier.clip(CircleShape).background(Scrim).clickable { a.acceptSkipPrompt() }
                .padding(horizontal = 16.dp, vertical = 8.dp))
    }
}

@Composable
private fun SpeedChip(a: BasePlayerActivity, onMenu: (Boolean) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        TextChip(if (a.speed == 1f) "倍速" else BasePlayerActivity.fmtSpeed(a.speed), selected = a.speed != 1f) { open = true; onMenu(true) }
        DropdownMenu(open, onDismissRequest = { open = false; onMenu(false) }) {
            PLAYER_SPEEDS.forEach { s ->
                DropdownMenuItem(text = { Text(BasePlayerActivity.fmtSpeed(s), fontWeight = if (s == a.speed) FontWeight.Bold else FontWeight.Normal) },
                    onClick = { a.chooseSpeed(s); open = false; onMenu(false) })
            }
        }
    }
}

@Composable
private fun AspectChip(a: BasePlayerActivity, onMenu: (Boolean) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        TextChip(a.aspect.label) { open = true; onMenu(true) }
        DropdownMenu(open, onDismissRequest = { open = false; onMenu(false) }) {
            AspectMode.entries.forEach { m ->
                DropdownMenuItem(text = { Text(m.label, fontWeight = if (m == a.aspect) FontWeight.Bold else FontWeight.Normal) },
                    onClick = { a.chooseAspect(m); open = false; onMenu(false) })
            }
        }
    }
}

@Composable
private fun MoreMenu(a: BasePlayerActivity, onMenu: (Boolean) -> Unit, onInfo: () -> Unit) {
    var open by remember { mutableStateOf(false) }
    var timer by remember { mutableStateOf(false) }
    fun close() { open = false; timer = false; onMenu(false) }
    Box {
        IconButton(onClick = { open = true; onMenu(true) }) { Icon(Icons.Filled.MoreHoriz, "更多", tint = OnVideo) }
        DropdownMenu(open, onDismissRequest = { close() }) {
            if (!timer) {
                DropdownMenuItem(text = { Text("画中画") }, onClick = { close(); a.enterPip() })
                DropdownMenuItem(text = { Text("离开时：${PlayerPrefs.BACKGROUND_LABELS[a.backgroundMode]}") }, onClick = { a.cycleBackgroundMode() })
                DropdownMenuItem(text = { Text("定时关闭：${if (a.sleep.active) a.sleep.label else "关"}") }, onClick = { timer = true })
                DropdownMenuItem(text = { Text("长按倍速：${BasePlayerActivity.fmtSpeed(a.boostSpeed)}") }, onClick = { a.cycleBoost() })
                if (!a.isLive) {
                    DropdownMenuItem(text = { Text("设当前为片头结束") }, onClick = { close(); a.markIntro() })
                    DropdownMenuItem(text = { Text("设当前为片尾开始") }, onClick = { close(); a.markOutro() })
                    if (a.skip.introMs > 0 || a.skip.outroMs > 0)
                        DropdownMenuItem(text = { Text("清除片头片尾") }, onClick = { close(); a.clearSkip() })
                }
                DropdownMenuItem(text = { Text("切换音轨") }, onClick = { close(); a.cycleAudio() })
                DropdownMenuItem(text = { Text("切换字幕") }, onClick = { close(); a.cycleSubtitle() })
                DropdownMenuItem(text = { Text("内核：${a.engineName}（点击切换）") }, onClick = { close(); a.switchEngine() })
                DropdownMenuItem(text = { Text("播放信息") }, onClick = { close(); onInfo() })
            } else {
                listOf(15, 30, 60).forEach { m ->
                    DropdownMenuItem(text = { Text("${m}分钟后") }, onClick = { a.chooseSleep(SleepTimer.minutes(m, System.currentTimeMillis())); close() })
                }
                DropdownMenuItem(text = { Text("播完本集") }, onClick = { a.chooseSleep(SleepTimer.endOfEpisode()); close() })
                DropdownMenuItem(text = { Text("关闭定时") }, onClick = { a.chooseSleep(SleepTimer.OFF); close() })
            }
        }
    }
}

@Composable
private fun LockOnly(a: BasePlayerActivity) {
    Box(Modifier.fillMaxSize()) {
        IconButton(onClick = { a.locked = false },
            modifier = Modifier.align(Alignment.CenterStart).safeDrawingPadding().padding(start = 12.dp).clip(CircleShape).background(Scrim)) {
            Icon(Icons.Filled.Lock, "解锁", tint = Accent)
        }
    }
}

@Composable
private fun IndicatorPill(ind: BasePlayerActivity.Indicator, modifier: Modifier) {
    Column(modifier.clip(MaterialTheme.shapes.small).background(Scrim).padding(horizontal = 16.dp, vertical = 10.dp),
        horizontalAlignment = Alignment.CenterHorizontally) {
        Text(ind.text, color = OnVideo, fontSize = 14.sp)
        ind.progress?.let {
            LinearProgressIndicator(progress = { it }, color = Accent, trackColor = Color.White.copy(alpha = 0.3f),
                modifier = Modifier.padding(top = 8.dp).width(140.dp))
        }
    }
}

@Composable
private fun InfoBox(text: String, modifier: Modifier) {
    Text(text.ifBlank { "加载中…" }, color = OnVideo, fontSize = 12.sp,
        modifier = modifier.clip(MaterialTheme.shapes.small).background(Scrim).padding(8.dp))
}

@Composable
private fun BoxScope.SwitchingBox(text: String) {
    Column(Modifier.align(Alignment.Center).clip(MaterialTheme.shapes.medium).background(Scrim).padding(20.dp),
        horizontalAlignment = Alignment.CenterHorizontally) {
        CircularProgressIndicator(color = Accent, modifier = Modifier.size(32.dp))
        Text(text, color = OnVideo, fontSize = 14.sp, modifier = Modifier.padding(top = 12.dp))
    }
}

@Composable
private fun BoxScope.ErrorCard(a: BasePlayerActivity, message: String) {
    Surface(
        modifier = Modifier.align(Alignment.Center).padding(24.dp).width(320.dp),
        shape = MaterialTheme.shapes.large,
        color = Color(0xF0202020),
    ) {
        Column(Modifier.padding(20.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Text(message, color = OnVideo, fontSize = 15.sp, textAlign = TextAlign.Center)
            if (a.errorDetail.isNotBlank()) {
                Text(a.errorDetail, color = OnVideoMuted, fontSize = 12.sp, maxLines = 3, overflow = TextOverflow.Ellipsis,
                    textAlign = TextAlign.Center, modifier = Modifier.padding(top = 8.dp))
            }
            Row(Modifier.padding(top = 16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                // Card is always dark: white button, black text (theme colors made the text invisible, user 12-19).
                Button(onClick = { a.retryAny() }, colors = androidx.compose.material3.ButtonDefaults.buttonColors(
                    containerColor = Color.White, contentColor = Color.Black)) { Text("重试") }
                if (a.canSwitchLine) OutlinedButton(onClick = { a.switchLine() }) { Text("换线路", color = OnVideo) }
            }
        }
    }
}

/** 线路 tabs + 选集 grid for the landscape side panel. */
@Composable
private fun EpisodeContent(a: BasePlayerActivity, dark: Boolean, onPicked: () -> Unit) {
    val nav = a.nav
    val text = if (dark) OnVideo else MaterialTheme.colorScheme.onBackground
    val cell = if (dark) Color.White.copy(alpha = 0.1f) else MaterialTheme.colorScheme.surfaceVariant
    // Selected 线路 / 集: filled with the text colour, label inverted.
    val inverted = if (dark) Color.Black else MaterialTheme.colorScheme.background
    if (nav.lines.size > 1) {
        Text(if (a.isLive) "换源" else "线路", color = text, style = MaterialTheme.typography.titleSmall)
        LazyRow(Modifier.padding(vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            itemsIndexed(nav.lines) { i, name ->
                val sel = i == nav.line
                Text(name, color = if (sel) inverted else text, fontSize = 13.sp, maxLines = 1,
                    modifier = Modifier.clip(MaterialTheme.shapes.small)
                        .background(if (sel) text else cell)
                        .clickable { if (!sel) { a.selectLine(i); onPicked() } }
                        .padding(horizontal = 14.dp, vertical = 8.dp))
            }
        }
    }
    if (nav.episodes.size > 1) {
        Text("选集（${nav.episodes.size}）", color = text, style = MaterialTheme.typography.titleSmall,
            modifier = Modifier.padding(vertical = 4.dp))
        val grid = rememberLazyGridState(initialFirstVisibleItemIndex = nav.episode.coerceAtLeast(0))
        LazyVerticalGrid(
            columns = GridCells.Adaptive(72.dp), state = grid,
            contentPadding = PaddingValues(vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            itemsIndexed(nav.episodes) { i, name ->
                val sel = i == nav.episode
                Box(
                    Modifier.clip(MaterialTheme.shapes.small).background(if (sel) text else cell)
                        .clickable { a.selectEpisode(i); onPicked() }.padding(horizontal = 6.dp, vertical = 12.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(name, color = if (sel) inverted else text, fontSize = 13.sp,
                        fontWeight = if (sel) FontWeight.SemiBold else FontWeight.Normal,
                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }
    } else if (nav.lines.size <= 1) {
        Text("单集视频", color = if (dark) OnVideoMuted else MaterialTheme.colorScheme.onSurfaceVariant,
            style = MaterialTheme.typography.bodySmall)
    }
}


/** Short drama, controls hidden: title and "第 N 集 · 共 M 集  选集" at the bottom left, over the picture. */
@Composable
private fun ShortDramaInfo(a: BasePlayerActivity, onEpisodes: () -> Unit) {
    val nav = a.nav
    Column(Modifier.fillMaxWidth().background(Brush.verticalGradient(listOf(Color.Transparent, Scrim)))
        .safeDrawingPadding().padding(start = 16.dp, end = 16.dp, top = 24.dp, bottom = 20.dp)) {
        Text((PlaybackSession.info?.name ?: a.videoTitle).ifBlank { a.episodeTitle }, color = OnVideo, fontSize = 17.sp,
            fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
        if (nav.episodes.size > 1) Text("第 ${nav.episode + 1} 集 · 共 ${nav.episodes.size} 集  选集 ›", color = OnVideoMuted, fontSize = 14.sp,
            modifier = Modifier.padding(top = 6.dp).clip(MaterialTheme.shapes.small).clickable { onEpisodes() }.padding(vertical = 6.dp))
    }
}
