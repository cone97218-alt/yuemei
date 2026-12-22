package com.yuemei.themebridge.ui.components

import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.yuemei.themebridge.format.ColorUtils
import com.yuemei.themebridge.model.ModeColors
import com.yuemei.themebridge.model.ReaderMode
import com.yuemei.themebridge.model.ThemeAssets
import com.yuemei.themebridge.model.UnifiedTheme
import com.yuemei.themebridge.store.ThemeStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

fun String?.toComposeColor(fallback: Color = Color(0xFF888888)): Color {
    val argb = ColorUtils.parse(this) ?: return fallback
    return Color(argb)
}

/** 异步从主题资源目录读取图片。 */
@Composable
fun rememberAssetImage(store: ThemeStore, themeId: String, assetName: String?): ImageBitmap? {
    val bitmap by produceState<ImageBitmap?>(initialValue = null, themeId, assetName) {
        value = if (assetName.isNullOrBlank()) null else withContext(Dispatchers.IO) {
            runCatching {
                store.assetFile(themeId, assetName)?.let { f ->
                    // 预览用图降采样，避免大背景图占满内存
                    val opts = BitmapFactory.Options().apply { inSampleSize = 2 }
                    BitmapFactory.decodeFile(f.absolutePath, opts)?.asImageBitmap()
                }
            }.getOrNull()
        }
    }
    return bitmap
}

/** 小型主题预览卡片：模拟书架界面。 */
@Composable
fun BookshelfMock(
    theme: UnifiedTheme,
    dark: Boolean,
    store: ThemeStore,
    modifier: Modifier = Modifier,
    showChrome: Boolean = true,
) {
    val mode = if (dark) theme.dark else theme.light
    val bg = mode.background.toComposeColor(if (dark) Color(0xFF121214) else Color(0xFFFAF8F4))
    val onBg = mode.onBackground.toComposeColor(if (dark) Color(0xFFE8E6E2) else Color(0xFF282624))
    val surface = mode.surface.toComposeColor(Color(0xFFE8E4DC))
    val bottom = mode.bottomBar.toComposeColor(surface)
    val primary = mode.primary.toComposeColor(Color(0xFF6750A4))
    val secondary = mode.secondary.toComposeColor(primary)
    val onVar = mode.onSurfaceVariant.toComposeColor(onBg.copy(alpha = 0.6f))
    val bgImage = rememberAssetImage(store, theme.id, if (dark) theme.assets.bgDark else theme.assets.bgLight)
    val coverNames = if (dark) theme.assets.coverDark.ifEmpty { theme.assets.coverLight } else theme.assets.coverLight.ifEmpty { theme.assets.coverDark }
    val cover0 = rememberAssetImage(store, theme.id, coverNames.getOrNull(0))
    val cover1 = rememberAssetImage(store, theme.id, coverNames.getOrNull(1))
    val cover2 = rememberAssetImage(store, theme.id, coverNames.getOrNull(2))
    val covers = listOf(cover0, cover1, cover2)

    Box(modifier = modifier.clip(RoundedCornerShape(14.dp)).background(bg)) {
        if (bgImage != null) {
            Image(bitmap = bgImage, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
            Box(Modifier.fillMaxSize().background(bg.copy(alpha = 0.45f)))
        }
        Column(Modifier.fillMaxSize().padding(horizontal = 10.dp, vertical = 8.dp)) {
            if (showChrome) {
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                    Text("书架", color = onBg, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                    Spacer(Modifier.weight(1f))
                    Box(Modifier.size(14.dp).clip(CircleShape).background(primary.copy(alpha = 0.9f)))
                }
                Spacer(Modifier.height(8.dp))
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                for (i in 0..2) {
                    Column(Modifier.weight(1f)) {
                        val cover = covers.getOrNull(i)
                        Box(
                            Modifier
                                .fillMaxWidth()
                                .aspectRatio(0.68f)
                                .clip(RoundedCornerShape(6.dp))
                                .background(
                                    if (cover == null) Brush.linearGradient(
                                        listOf(
                                            if (i == 0) primary.copy(alpha = 0.85f) else surface,
                                            if (i == 1) secondary.copy(alpha = 0.75f) else surface.copy(alpha = 0.9f),
                                        )
                                    ) else Brush.linearGradient(listOf(Color.Transparent, Color.Transparent))
                                )
                        ) {
                            if (cover != null) {
                                Image(bitmap = cover, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
                            } else {
                                Box(
                                    Modifier.align(Alignment.TopStart).padding(5.dp).fillMaxWidth(0.55f).height(3.dp)
                                        .clip(RoundedCornerShape(2.dp)).background(onBg.copy(alpha = 0.55f))
                                )
                            }
                        }
                        Spacer(Modifier.height(4.dp))
                        Box(Modifier.fillMaxWidth(0.8f).height(3.dp).clip(RoundedCornerShape(2.dp)).background(onVar.copy(alpha = 0.7f)))
                    }
                }
            }
            Spacer(Modifier.weight(1f))
            if (showChrome) {
                Row(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(bottom).padding(vertical = 5.dp),
                    horizontalArrangement = Arrangement.SpaceEvenly, verticalAlignment = Alignment.CenterVertically
                ) {
                    for (i in 0..4) {
                        Box(
                            Modifier.size(if (i == 1) 9.dp else 7.dp).clip(CircleShape)
                                .background(if (i == 1) primary else onVar.copy(alpha = 0.65f))
                        )
                    }
                }
            }
        }
    }
}

/** 阅读页预览：正文配色、背景图、强调色。 */
@Composable
fun ReaderMock(
    theme: UnifiedTheme,
    dark: Boolean,
    store: ThemeStore,
    modifier: Modifier = Modifier,
) {
    val reader = theme.reader
    val mode: ReaderMode = when {
        reader != null -> if (dark) reader.dark else reader.light
        else -> {
            val m = if (dark) theme.dark else theme.light
            ReaderMode(bgColor = m.background, textColor = m.onBackground, accentColor = m.primary)
        }
    }
    val appMode: ModeColors = if (dark) theme.dark else theme.light
    val bg = (mode.bgColor ?: appMode.background).toComposeColor(if (dark) Color(0xFF121212) else Color(0xFFF2EFE9))
    val text = (mode.textColor ?: appMode.onBackground).toComposeColor(Color(0xFF333333))
    val accent = (mode.accentColor ?: appMode.primary).toComposeColor(Color(0xFF8A5A00))
    val bgImage = rememberAssetImage(store, theme.id, mode.bgImage)

    Box(modifier = modifier.clip(RoundedCornerShape(14.dp)).background(bg)) {
        if (bgImage != null) {
            Image(bitmap = bgImage, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
            Box(Modifier.fillMaxSize().background(bg.copy(alpha = (100 - mode.bgAlpha.coerceIn(0, 100)) / 100f)))
        }
        Column(Modifier.fillMaxSize().padding(horizontal = 16.dp, vertical = 12.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text("第一章  远行", color = text.copy(alpha = 0.55f), fontSize = 9.sp)
                Spacer(Modifier.weight(1f))
                Text("21:36", color = text.copy(alpha = 0.55f), fontSize = 9.sp)
            }
            Spacer(Modifier.height(10.dp))
            Text("风从山谷里吹来", color = text, fontSize = 15.sp, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(8.dp))
            val lines = listOf(
                "傍晚的时候，云层压得很低，远处的山脊像被人用",
                "淡墨轻轻描过一遍。他合上书，听见屋檐下的风铃",
                "响了两声，又慢慢安静下来。",
                "「明天一早就走。」他对自己说。桌上的灯还亮着，",
                "光落在纸页上，把那些读过的句子照得格外温柔。",
                "窗外的雨终于落了下来，细细密密，像谁在低声说话。",
            )
            for ((i, line) in lines.withIndex()) {
                Text(
                    line, color = if (i == 3) accent else text, fontSize = 11.sp, lineHeight = 19.sp,
                    maxLines = 1, overflow = TextOverflow.Clip,
                )
            }
            Spacer(Modifier.weight(1f))
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text("12%", color = text.copy(alpha = 0.55f), fontSize = 9.sp)
                Spacer(Modifier.weight(1f))
                Text("第 3/24 页", color = text.copy(alpha = 0.55f), fontSize = 9.sp)
            }
        }
    }
}

@Composable
fun ColorDots(colors: List<Color>, size: Dp = 22.dp, modifier: Modifier = Modifier) {
    Row(modifier, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        for (c in colors) {
            Box(
                Modifier.size(size).clip(CircleShape).background(c)
                    .border(1.dp, MaterialTheme.colorScheme.outlineVariant, CircleShape)
            )
        }
    }
}

@Composable
fun SectionLabel(text: String, modifier: Modifier = Modifier) {
    Text(
        text, modifier = modifier, style = MaterialTheme.typography.labelLarge,
        color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.SemiBold,
    )
}

@Composable
fun NoteCard(text: String, modifier: Modifier = Modifier, isWarning: Boolean = false) {
    val container = if (isWarning) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surfaceContainerHigh
    val content = if (isWarning) MaterialTheme.colorScheme.onSecondaryContainer else MaterialTheme.colorScheme.onSurfaceVariant
    Surface(color = container, shape = RoundedCornerShape(10.dp), modifier = modifier.fillMaxWidth()) {
        Text(text, color = content, fontSize = 12.sp, lineHeight = 18.sp, modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp))
    }
}

/** 主题来源的小徽标。 */
@Composable
fun SourceBadge(theme: UnifiedTheme, modifier: Modifier = Modifier) {
    val color = when (theme.source) {
        com.yuemei.themebridge.model.AppKind.MD3 -> Color(0xFF1F5C4D)
        com.yuemei.themebridge.model.AppKind.ARC -> Color(0xFF7A4B9E)
        com.yuemei.themebridge.model.AppKind.REEDEN -> Color(0xFFB4532A)
        com.yuemei.themebridge.model.AppKind.READINGO -> Color(0xFF2C6B9E)
        else -> Color(0xFF666666)
    }
    Surface(color = color.copy(alpha = 0.14f), shape = RoundedCornerShape(6.dp), modifier = modifier) {
        Text(
            theme.source.short, color = color, fontSize = 10.sp, fontWeight = FontWeight.Bold,
            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
        )
    }
}

/** 主题的迷你色板（主色/辅色/背景/文字/卡片）。 */
fun paletteOf(theme: UnifiedTheme, dark: Boolean): List<Color> {
    val m = if (dark) theme.dark else theme.light
    return listOf(
        m.primary.toComposeColor(Color(0xFF6750A4)),
        m.secondary.toComposeColor(Color(0xFF7A5B16)),
        m.background.toComposeColor(Color(0xFFFAF8F4)),
        m.surface.toComposeColor(Color(0xFFE8E4DC)),
        m.onBackground.toComposeColor(Color(0xFF282624)),
    )
}
