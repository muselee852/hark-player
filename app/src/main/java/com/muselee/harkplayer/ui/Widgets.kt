package com.muselee.harkplayer.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.material3.ripple
import androidx.compose.runtime.getValue
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.Dp
import com.muselee.harkplayer.ui.theme.LocalPalette
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import coil3.network.NetworkHeaders
import coil3.network.httpHeaders
import coil3.request.ImageRequest
import com.muselee.harkplayer.data.Vod
import com.muselee.harkplayer.ui.theme.Cinema

/** Cover with the request headers a plugin declared (e.g. Referer for hot-link protected images). */
@Composable
internal fun imageModel(url: String, headers: Map<String, String>): Any {
    if (headers.isEmpty()) return url
    val context = LocalContext.current
    return remember(url, headers) {
        ImageRequest.Builder(context).data(url)
            .httpHeaders(NetworkHeaders.Builder().apply { headers.forEach { (k, v) -> set(k, v) } }.build())
            .build()
    }
}

/** "类型 · 年份" under a poster; empty when the source gave neither. */
internal fun Vod.subtitle(): String = listOf(typeName, year).filter { it.isNotBlank() }.joinToString(" · ")

/** 2:3 poster: cover, remarks ("更新至N集") bottom-right over a shade, title and "类型 · 年份" below. */
@Composable
internal fun PosterCard(v: Vod, modifier: Modifier = Modifier, onClick: () -> Unit) {
    Column(modifier.clickable(interactionSource = null, indication = null, onClick = onClick)) {
        Box(Modifier.fillMaxWidth().aspectRatio(2f / 3f).softShadow(RoundedCornerShape(12.dp)).background(MaterialTheme.colorScheme.surfaceVariant)) {
            AsyncImage(model = imageModel(v.pic, v.picHeaders), contentDescription = v.name, contentScale = ContentScale.Crop,
                modifier = Modifier.matchParentSize())
            if (v.remarks.isNotBlank()) {
                Text(v.remarks, style = MaterialTheme.typography.labelSmall, color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.align(Alignment.BottomEnd).padding(4.dp).clip(RoundedCornerShape(4.dp))
                        .background(Color(0x80000000)).padding(horizontal = 5.dp, vertical = 1.dp))
            }
        }
        Text(v.name, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier.padding(top = 8.dp, start = 2.dp, end = 2.dp))
        val sub = v.subtitle()
        if (sub.isNotEmpty()) Text(sub, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(horizontal = 2.dp))
    }
}

/** "热门电视剧            更多 ›" */
@Composable
internal fun SectionHeader(title: String, onMore: (() -> Unit)? = null) {
    Row(Modifier.fillMaxWidth().padding(top = 16.dp, bottom = 2.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, letterSpacing = 0.6.sp, modifier = Modifier.weight(1f))
        if (onMore != null) Text("更多 ›", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.clip(RoundedCornerShape(6.dp)).clickable(onClick = onMore).padding(4.dp))
    }
}

/** Empty / error state: a card with a Chinese explanation and an optional button (重试 / 去设置). */
@Composable
internal fun StateCard(text: String, modifier: Modifier = Modifier, button: String? = null, onClick: () -> Unit = {}) {
    Column(modifier.fillMaxWidth().padding(16.dp).raised(RoundedCornerShape(16.dp))
        .padding(20.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        if (button != null) PrimaryButton(button, onClick = onClick)
    }
}

/** Back arrow + title, for pages opened from 我的 / 设置. */
@Composable
internal fun PageTopBar(title: String, onBack: () -> Unit, centered: Boolean = false, actions: @Composable () -> Unit = {}) {
    Box(Modifier.fillMaxWidth().height(52.dp).padding(horizontal = 4.dp)) {
        Row(Modifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "返回") }
            Text(if (centered) "" else title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
            actions()
        }
        if (centered) Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, modifier = Modifier.align(Alignment.Center))
    }
}

/** Small grey group title + rounded card holding [ListRow]s. */
@Composable
internal fun ListGroup(title: String?, content: @Composable ColumnScope.() -> Unit) {
    if (title != null) Text(title, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
        letterSpacing = 0.6.sp, modifier = Modifier.padding(start = 24.dp, top = 24.dp, bottom = 8.dp))
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp).raised(RoundedCornerShape(16.dp)), content = content)
}

/** Label + grey value + ›. No dividers inside cards (rows are separated by padding); [divider] is ignored. */
@Composable
internal fun ListRow(icon: ImageVector?, label: String, value: String = "", @Suppress("UNUSED_PARAMETER") divider: Boolean = true, onClick: (() -> Unit)?) {
    Row(Modifier.fillMaxWidth().then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
        .padding(horizontal = 16.dp, vertical = 15.dp), verticalAlignment = Alignment.CenterVertically) {
        if (icon != null) { Icon(icon, null, tint = MaterialTheme.colorScheme.onSurface, modifier = Modifier.size(20.dp)); Spacer(Modifier.width(12.dp)) }
        Text(label, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
        if (value.isNotEmpty()) Text(value, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(start = 8.dp))
        if (onClick != null) Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(20.dp))
    }
}

/** "mm:ss" or "h:mm:ss". */
internal fun clock(ms: Long): String {
    val s = (ms / 1000).coerceAtLeast(0)
    return if (s >= 3600) "%d:%02d:%02d".format(s / 3600, s / 60 % 60, s % 60) else "%02d:%02d".format(s / 60, s % 60)
}

/** Raised module: soft drop shadow, surface (or glossy [accent]) gradient, 1dp top highlight; [pressed] sinks it. */
@Composable
internal fun Modifier.raised(shape: Shape = RoundedCornerShape(16.dp), elevation: Dp = 6.dp, pressed: Boolean = false, accent: Boolean = false): Modifier {
    val p = LocalPalette.current
    val e by animateDpAsState(if (pressed) elevation / 4 else elevation, tween(120), label = "raise")
    // The shadow layer also clips to the shape (one layer per module instead of two).
    return this.shadow(e, shape, clip = true, ambientColor = p.shadow, spotColor = p.shadow)
        .background(if (accent) p.accentBrush else p.surfaceBrush)
        .border(1.dp, p.highlightBrush, shape)
}

/** A raised module you can tap: its shadow shrinks while pressed so it looks pushed in. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun Modifier.raisedClickable(shape: Shape = RoundedCornerShape(16.dp), elevation: Dp = 6.dp, accent: Boolean = false,
                                      enabled: Boolean = true, onLongClick: (() -> Unit)? = null, onClick: () -> Unit): Modifier {
    val src = remember { MutableInteractionSource() }
    val pressed by src.collectIsPressedAsState()
    return raised(shape, elevation, pressed, accent)
        .combinedClickable(interactionSource = src, indication = ripple(), enabled = enabled, onLongClick = onLongClick, onClick = onClick)
}

/** Soft shadow under a poster / banner / thumbnail; also clips to [shape] (no extra clip layer needed). */
@Composable
internal fun Modifier.softShadow(shape: Shape, elevation: Dp = 6.dp): Modifier {
    val p = LocalPalette.current
    return shadow(elevation, shape, clip = true, ambientColor = p.shadow, spotColor = p.shadow)
}

/** The screen's one primary action: glossy black (day) / white (night) with inverted text. */
@Composable
internal fun PrimaryButton(text: String, modifier: Modifier = Modifier, enabled: Boolean = true, onClick: () -> Unit) {
    Box(modifier.alpha(if (enabled) 1f else 0.4f).raisedClickable(RoundedCornerShape(14.dp), 6.dp, accent = true, enabled = enabled, onClick = onClick)
        .padding(horizontal = 20.dp, vertical = 13.dp), contentAlignment = Alignment.Center) {
        Text(text, color = LocalPalette.current.onAccent, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Medium)
    }
}
