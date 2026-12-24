package com.yuemei.themebridge.ui.components

import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Icon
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
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.yuemei.themebridge.format.ColorUtils
import com.yuemei.themebridge.model.ModeColors
import com.yuemei.themebridge.model.ReaderMode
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
                    val opts = BitmapFactory.Options().apply { inSampleSize = 2 }
                    BitmapFactory.decodeFile(f.absolutePath, opts)?.asImageBitmap()
                }
            }.getOrNull()
        }
    }
    return bitmap
}

private val SAMPLE_TITLES = listOf("山海旧事", "长夜将明", "风从谷底来", "北岛手记", "人间草木", "归途", "夜航船", "南山南", "小镇来信")
private val SAMPLE_AUTHORS = listOf("沈砚", "林见秋", "周行", "苏白", "陈一鸣", "佚名", "顾青", "叶舟", "陈默")

/** 按 360dp 手机宽度等比缩放的系数，让预览与真机比例一致。 */
private fun scaleOf(widthDp: Float): Float = (widthDp / 360f).coerceIn(0.25f, 1.4f)

/** 手机外框：把预览包在一台圆角手机里，比例与真机一致。 */
@Composable
fun PhoneFrame(
    modifier: Modifier = Modifier,
    dark: Boolean = false,
    content: @Composable BoxScope.() -> Unit,
) {
    val bezel = if (dark) Color(0xFF17171A) else Color(0xFF232327)
    Box(
        modifier
            .clip(RoundedCornerShape(30.dp))
            .background(bezel)
            .padding(5.dp)
            .clip(RoundedCornerShape(25.dp)),
        content = content,
    )
}

/** 模拟系统状态栏（时间 + 信号 + 电量）。 */
@Composable
private fun StatusBarMock(color: Color, s: Float, time: String = "9:41") {
    Row(
        Modifier.fillMaxWidth().height((26 * s).dp).padding(horizontal = (20 * s).dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(time, color = color, fontSize = (11.5f * s).sp, fontWeight = FontWeight.SemiBold)
        Spacer(Modifier.weight(1f))
        Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy((2 * s).dp)) {
            for (i in 0..3) {
                Box(
                    Modifier.width((2.6f * s).dp).height(((3.5f + i * 1.8f) * s).dp)
                        .clip(RoundedCornerShape((1 * s).dp)).background(color)
                )
            }
        }
        Spacer(Modifier.width((5 * s).dp))
        Box(
            Modifier.width((19 * s).dp).height((9.5f * s).dp)
                .clip(RoundedCornerShape((3 * s).dp)).background(color.copy(alpha = 0.32f))
        ) {
            Box(
                Modifier.align(Alignment.CenterStart).fillMaxHeight().fillMaxWidth(0.72f)
                    .clip(RoundedCornerShape((2 * s).dp)).background(color)
            )
        }
    }
}

/**
 * 书架预览：按真机布局等比缩放绘制（状态栏、顶栏、搜索框、三列书封、底栏图标）。
 * 底栏图标与封面优先用主题自带资源，没有则用系统图标 / 渐变占位。
 */
@Composable
fun BookshelfMock(
    theme: UnifiedTheme,
    dark: Boolean,
    store: ThemeStore,
    modifier: Modifier = Modifier,
    showChrome: Boolean = true,
    cornerRadius: Dp = 16.dp,
) {
    val mode = if (dark) theme.dark else theme.light
    val bg = mode.background.toComposeColor(if (dark) Color(0xFF121214) else Color(0xFFFAF8F4))
    val onBg = mode.onBackground.toComposeColor(if (dark) Color(0xFFE8E6E2) else Color(0xFF282624))
    val surface = mode.surface.toComposeColor(Color(0xFFE8E4DC))
    val shelf = mode.shelf.toComposeColor(surface)
    val barColor = mode.bottomBar.toComposeColor(surface)
    val primary = mode.primary.toComposeColor(Color(0xFF6750A4))
    val secondary = mode.secondary.toComposeColor(primary)
    val onVar = mode.onSurfaceVariant.toComposeColor(onBg.copy(alpha = 0.62f))
    val bgImage = rememberAssetImage(store, theme.id, if (dark) theme.assets.bgDark else theme.assets.bgLight)
    val imageAlpha = ((theme.containerBgOpacity ?: 100) / 100f).coerceIn(0f, 1f)
    val coverNames = if (dark) theme.assets.coverDark.ifEmpty { theme.assets.coverLight } else theme.assets.coverLight.ifEmpty { theme.assets.coverDark }
    val covers = (0..8).map { i -> rememberAssetImage(store, theme.id, coverNames.getOrNull(i)) }
    val nav = theme.assets.navIcons
    val navShelf = rememberAssetImage(store, theme.id, nav["bookshelf.selected"] ?: nav["bookshelf"] ?: nav["home"])
    val navExplore = rememberAssetImage(store, theme.id, nav["explore"])
    val navRss = rememberAssetImage(store, theme.id, nav["rss"])
    val navMy = rememberAssetImage(store, theme.id, nav["my"])

    BoxWithConstraints(modifier.clip(RoundedCornerShape(cornerRadius)).background(bg)) {
        val s = scaleOf(maxWidth.value)
        if (bgImage != null) {
            Image(
                bitmap = bgImage, contentDescription = null, contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(), alpha = imageAlpha,
            )
        }
        Column(Modifier.fillMaxSize()) {
            if (showChrome) StatusBarMock(onBg.copy(alpha = 0.88f), s)
            // 顶栏：书架 + 搜索 + 更多
            Row(
                Modifier.fillMaxWidth().padding(horizontal = (16 * s).dp, vertical = (2 * s).dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("书架", color = onBg, fontSize = (21 * s).sp, fontWeight = FontWeight.Bold)
                Spacer(Modifier.weight(1f))
                Icon(Icons.Default.Search, contentDescription = null, tint = onBg.copy(alpha = 0.85f), modifier = Modifier.size((20 * s).dp))
                Spacer(Modifier.width((14 * s).dp))
                Icon(Icons.Default.MoreVert, contentDescription = null, tint = onBg.copy(alpha = 0.85f), modifier = Modifier.size((20 * s).dp))
            }
            Spacer(Modifier.height((6 * s).dp))
            // 搜索框
            Row(
                Modifier.padding(horizontal = (16 * s).dp).fillMaxWidth().height((32 * s).dp)
                    .clip(RoundedCornerShape((16 * s).dp)).background(surface.copy(alpha = 0.9f))
                    .padding(horizontal = (12 * s).dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(Icons.Default.Search, contentDescription = null, tint = onVar, modifier = Modifier.size((14 * s).dp))
                Spacer(Modifier.width((6 * s).dp))
                Text("搜索书名或作者", color = onVar, fontSize = (11 * s).sp, maxLines = 1)
            }
            Spacer(Modifier.height((10 * s).dp))
            // 三列书封（两行，自适应剩余高度）
            Column(
                Modifier.fillMaxWidth().weight(1f).padding(horizontal = (14 * s).dp),
                verticalArrangement = Arrangement.spacedBy((11 * s).dp),
            ) {
                for (row in 0 until 3) {
                    Row(
                        Modifier.fillMaxWidth().weight(1f),
                        horizontalArrangement = Arrangement.spacedBy((10 * s).dp),
                    ) {
                        for (col in 0..2) {
                            val idx = row * 3 + col
                            val cover = covers.getOrNull(idx)
                            Column(Modifier.weight(1f).fillMaxHeight()) {
                                Box(
                                    Modifier.fillMaxWidth().weight(1f)
                                        .clip(RoundedCornerShape((6 * s).dp)).background(shelf)
                                ) {
                                    if (cover != null) {
                                        Image(bitmap = cover, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
                                    } else {
                                        Box(
                                            Modifier.fillMaxSize().background(
                                                Brush.linearGradient(
                                                    listOf(
                                                        if (idx % 2 == 0) primary.copy(alpha = 0.82f) else secondary.copy(alpha = 0.68f),
                                                        primary.copy(alpha = 0.48f),
                                                    )
                                                )
                                            )
                                        )
                                        Text(
                                            SAMPLE_TITLES[idx], color = Color.White, fontSize = (10.5f * s).sp,
                                            fontWeight = FontWeight.Bold, lineHeight = (13 * s).sp,
                                            modifier = Modifier.padding((7 * s).dp),
                                        )
                                    }
                                }
                                Spacer(Modifier.height((4 * s).dp))
                                Text(
                                    SAMPLE_TITLES[idx], color = onBg, fontSize = (11 * s).sp,
                                    fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    SAMPLE_AUTHORS[idx], color = onVar, fontSize = (9.5f * s).sp,
                                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }
                }
            }
            Spacer(Modifier.height((4 * s).dp))
            // 底栏
            if (showChrome) {
                Row(
                    Modifier.fillMaxWidth().background(barColor.copy(alpha = if (bgImage != null) 0.9f else 1f))
                        .padding(vertical = (6 * s).dp, horizontal = (8 * s).dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    val items = listOf(
                        Triple("书架", navShelf, Icons.Default.Home),
                        Triple("发现", navExplore, Icons.Default.Search),
                        Triple("订阅", navRss, Icons.Default.Notifications),
                        Triple("我的", navMy, Icons.Default.Person),
                    )
                    items.forEachIndexed { i, (label, icon, fallback) ->
                        val selected = i == 0
                        val tint = if (selected) primary else onVar
                        Column(
                            Modifier.weight(1f),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy((2 * s).dp),
                        ) {
                            Box(
                                Modifier.width((44 * s).dp).height((24 * s).dp)
                                    .clip(RoundedCornerShape((12 * s).dp))
                                    .background(if (selected) primary.copy(alpha = 0.16f) else Color.Transparent),
                                contentAlignment = Alignment.Center,
                            ) {
                                if (icon != null) {
                                    Image(
                                        bitmap = icon, contentDescription = null, contentScale = ContentScale.Fit,
                                        modifier = Modifier.size((18 * s).dp),
                                    )
                                } else {
                                    Icon(fallback, contentDescription = null, tint = tint, modifier = Modifier.size((18 * s).dp))
                                }
                            }
                            Text(
                                label, color = tint, fontSize = (9.5f * s).sp,
                                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                                maxLines = 1, softWrap = false,
                            )
                        }
                    }
                }
            }
        }
    }
}

/** 阅读页预览：按主题的阅读排版（字号、行距、段距、缩进、边距、标题、页眉页脚、背景图透明度）等比渲染。 */
@Composable
fun ReaderMock(
    theme: UnifiedTheme,
    dark: Boolean,
    store: ThemeStore,
    modifier: Modifier = Modifier,
    cornerRadius: Dp = 16.dp,
) {
    val reader = theme.reader
    val appMode: ModeColors = if (dark) theme.dark else theme.light
    val mode: ReaderMode = reader?.let { if (dark) it.dark else it.light }
        ?: ReaderMode(bgColor = appMode.background, textColor = appMode.onBackground, accentColor = appMode.primary)
    val bg = (mode.bgColor ?: appMode.background).toComposeColor(if (dark) Color(0xFF121212) else Color(0xFFF2EFE9))
    val text = (mode.textColor ?: appMode.onBackground).toComposeColor(Color(0xFF333333))
    val accent = (mode.accentColor ?: appMode.primary).toComposeColor(Color(0xFF8A5A00))
    val bgImage = rememberAssetImage(store, theme.id, mode.bgImage)
    val imageAlpha = (mode.bgAlpha.coerceIn(0, 100)) / 100f

    val fontSize = (reader?.fontSize ?: 17).coerceIn(12, 30)
    val lineSpacing = (reader?.lineSpacing ?: 12).coerceIn(0, 60)
    val paraSpacing = (reader?.paragraphSpacing ?: 0).coerceIn(0, 40)
    val padL = (reader?.paddingLeft ?: 16).coerceIn(0, 60)
    val padR = (reader?.paddingRight ?: 16).coerceIn(0, 60)
    val padT = (reader?.paddingTop ?: 8).coerceIn(0, 80)
    val indent = reader?.paragraphIndent ?: "　　"
    val titleMode = reader?.titleMode ?: 0
    val titleSize = reader?.titleSize?.let { if (reader.titleSizeRelative == true) fontSize + it else it }?.coerceIn(10, 48) ?: (fontSize + 3)
    val titleWeight = reader?.titleWeight?.let { FontWeight(it.coerceIn(100, 900)) }
        ?: if (reader?.titleBold == false) FontWeight.Normal else FontWeight.Bold
    val bodyWeight = reader?.textWeight?.let { FontWeight(it.coerceIn(100, 900)) }
        ?: if (reader?.bold == true) FontWeight.Medium else FontWeight.Normal
    val titleColor = ((if (dark) reader?.titleColorNight ?: reader?.titleColor else reader?.titleColor)?.toComposeColor()) ?: text
    val headerColor = ((if (dark) reader?.tipHeaderColorNight ?: reader?.tipHeaderColor else reader?.tipHeaderColor)?.toComposeColor()) ?: text.copy(alpha = 0.55f)
    val footerColor = ((if (dark) reader?.tipFooterColorNight ?: reader?.tipFooterColor else reader?.tipFooterColor)?.toComposeColor()) ?: text.copy(alpha = 0.55f)
    val showHeader = reader?.headerMode != 2
    val showFooter = reader?.footerMode != 1
    val headerSize = (reader?.headerFontSize ?: 12).coerceIn(8, 24)
    val footerSize = (reader?.footerFontSize ?: 12).coerceIn(8, 24)
    val underlineMode = reader?.underlineMode ?: 0
    val letterSpacingEm = (reader?.letterSpacing ?: 0f).coerceIn(0f, 0.3f)
    val lineHeightSp = fontSize * 1.2f + lineSpacing

    val paras = listOf(
        "傍晚的时候，云层压得很低，远处的山脊像被人用淡墨轻轻描过一遍。他合上书，听见屋檐下的风铃响了两声，又慢慢安静下来。",
        "「明天一早就走。」他对自己说。桌上的灯还亮着，光落在纸页上，把那些读过的句子照得格外温柔。",
        "窗外的雨终于落了下来，细细密密，像谁在低声说话。远处的灯火一盏盏亮起，把湿漉漉的街面映成一条长长的河。",
        "他起身去关窗，风带着凉意涌进来，吹动了桌上的书页。那些字迹在灯下微微发亮，像是等了很久，终于等到有人把它们读完。",
        "夜深了，楼下的路灯把树影投在墙上，一晃一晃的。他重新坐下来，翻到折角的那一页，接着往下读。",
        "故事里的人还在赶路，翻过一座山，又遇见一条河。而他忽然觉得，这样的夜晚，安静得刚刚好。",
    )

    BoxWithConstraints(modifier.clip(RoundedCornerShape(cornerRadius)).background(bg)) {
        val s = scaleOf(maxWidth.value)
        if (bgImage != null) {
            Image(
                bitmap = bgImage, contentDescription = null, contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(), alpha = imageAlpha,
            )
        }
        Column(Modifier.fillMaxSize()) {
            StatusBarMock(text.copy(alpha = 0.62f), s, time = "21:36")
            Column(
                Modifier.fillMaxWidth().weight(1f).padding(
                    start = (padL * s).dp, end = (padR * s).dp, top = (padT * s).dp,
                )
            ) {
                if (showHeader) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            "第一章  远行", color = headerColor, fontSize = (headerSize * s).sp,
                            maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f),
                        )
                        Text("21:36", color = headerColor, fontSize = (headerSize * s).sp)
                    }
                    Spacer(Modifier.height((10 * s).dp))
                }
                if (titleMode != 2) {
                    Text(
                        "第一章  远行",
                        color = titleColor,
                        fontSize = (titleSize * s).sp,
                        lineHeight = (titleSize * 1.35f * s).sp,
                        fontWeight = titleWeight,
                        textAlign = if (titleMode == 1) TextAlign.Center else TextAlign.Start,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Spacer(Modifier.height(((titleSize * 0.5f + (reader?.titleBottomSpacing ?: 0)) * s).dp))
                }
                for ((i, p) in paras.withIndex()) {
                    val content = buildAnnotatedString {
                        append(indent)
                        if (i == 0) {
                            val mark = "云层压得很低"
                            val at = p.indexOf(mark)
                            append(p.substring(0, at))
                            withStyle(
                                SpanStyle(
                                    color = accent,
                                    textDecoration = when (underlineMode) {
                                        1 -> TextDecoration.Underline
                                        else -> null
                                    },
                                )
                            ) { append(mark) }
                            append(p.substring(at + mark.length))
                        } else {
                            append(p)
                        }
                    }
                    Text(
                        content,
                        color = text,
                        fontSize = (fontSize * s).sp,
                        lineHeight = (lineHeightSp * s).sp,
                        fontWeight = bodyWeight,
                        letterSpacing = (fontSize * letterSpacingEm * s).sp,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (i != paras.lastIndex) Spacer(Modifier.height((((paraSpacing + 2) * s).dp)))
                }
            }
            if (showFooter) {
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = ((padL + 4) * s).dp, vertical = (8 * s).dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("12%", color = footerColor, fontSize = (footerSize * s).sp)
                    Spacer(Modifier.weight(1f))
                    Text("第 3/24 页", color = footerColor, fontSize = (footerSize * s).sp)
                    Spacer(Modifier.weight(1f))
                    Text("21:36", color = footerColor, fontSize = (footerSize * s).sp)
                }
            }
        }
    }
}

@Composable
fun ColorDots(colors: List<Color>, size: Dp = 18.dp, modifier: Modifier = Modifier) {
    Row(modifier, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
        for (c in colors) {
            Box(
                Modifier.size(size).clip(CircleShape).background(c)
                    .border(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.8f), CircleShape)
            )
        }
    }
}

@Composable
fun NoteCard(text: String, modifier: Modifier = Modifier, isWarning: Boolean = false) {
    val container = if (isWarning) MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.6f) else MaterialTheme.colorScheme.surfaceContainer
    val content = if (isWarning) MaterialTheme.colorScheme.onSecondaryContainer else MaterialTheme.colorScheme.onSurfaceVariant
    Surface(color = container, shape = RoundedCornerShape(14.dp), modifier = modifier.fillMaxWidth()) {
        Text(text, color = content, fontSize = 12.sp, lineHeight = 18.sp, modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp))
    }
}

/** 主题来源的小徽标。 */
@Composable
fun SourceBadge(theme: UnifiedTheme, modifier: Modifier = Modifier) {
    val color = when (theme.source) {
        com.yuemei.themebridge.model.AppKind.MD3 -> Color(0xFF1F6B57)
        com.yuemei.themebridge.model.AppKind.ARC -> Color(0xFF7A4B9E)
        com.yuemei.themebridge.model.AppKind.REEDEN -> Color(0xFFB4532A)
        com.yuemei.themebridge.model.AppKind.READINGO -> Color(0xFF2C6B9E)
        else -> Color(0xFF666666)
    }
    Surface(color = color.copy(alpha = 0.12f), shape = RoundedCornerShape(6.dp), modifier = modifier) {
        Text(
            theme.source.short, color = color, fontSize = 10.sp, fontWeight = FontWeight.Bold,
            maxLines = 1, softWrap = false,
            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
        )
    }
}

/** 主题的迷你色板（主色 / 背景 / 卡片 / 文字 / 顶底栏）。 */
fun paletteOf(theme: UnifiedTheme, dark: Boolean): List<Color> {
    val m = if (dark) theme.dark else theme.light
    return listOf(
        m.primary.toComposeColor(Color(0xFF6750A4)),
        m.background.toComposeColor(Color(0xFFFAF8F4)),
        m.surface.toComposeColor(Color(0xFFE8E4DC)),
        m.onBackground.toComposeColor(Color(0xFF282624)),
        m.bottomBar.toComposeColor(Color(0xFFE0DDD6)),
    )
}
